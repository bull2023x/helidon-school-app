package com.example.myproject;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.spec.*;
import java.sql.*;
import java.time.*;
import java.util.*;

/** Persistent subscriptions, signing identity and transactional delivery queue. No email/IP/UA. */
final class WebPushStore {
    static final ObjectMapper JSON = new ObjectMapper();
    static final int MAX_SUBSCRIPTIONS = 1000;
    private final PageViewStore.Connections connections;
    private volatile boolean initialized;
    private KeyPair keys;
    WebPushStore(PageViewStore.Connections connections) { this.connections = connections; }
    boolean configured() { return connections != null; }

    synchronized KeyPair initialize() throws Exception {
        if (initialized) return keys;
        if (!configured()) throw new SQLException("Push database unavailable");
        WebPushService.installCrypto();
        try (Connection c = connections.open(); Statement s = c.createStatement()) {
            // Additive, idempotent migrations, also exercised against real PostgreSQL in CI.
            s.execute("CREATE TABLE IF NOT EXISTS school_push_identity (id INTEGER PRIMARY KEY, public_key TEXT NOT NULL, private_key TEXT NOT NULL)");
            s.execute("CREATE TABLE IF NOT EXISTS school_push_subscriptions (owner_hash VARCHAR(64) PRIMARY KEY, endpoint_hash VARCHAR(64) UNIQUE NOT NULL, endpoint TEXT NOT NULL, p256dh TEXT NOT NULL, auth TEXT NOT NULL, touched TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL)");
            s.execute("CREATE TABLE IF NOT EXISTS school_push_choices (owner_hash VARCHAR(64) REFERENCES school_push_subscriptions(owner_hash) ON DELETE CASCADE, school_id BIGINT NOT NULL, PRIMARY KEY(owner_hash,school_id))");
            s.execute("CREATE TABLE IF NOT EXISTS school_push_snapshots (school_id BIGINT PRIMARY KEY, fingerprint VARCHAR(64) NOT NULL, revision BIGINT NOT NULL)");
            s.execute("CREATE TABLE IF NOT EXISTS school_push_queue (owner_hash VARCHAR(64) REFERENCES school_push_subscriptions(owner_hash) ON DELETE CASCADE, school_id BIGINT NOT NULL, revision BIGINT NOT NULL, payload TEXT NOT NULL, attempts INTEGER DEFAULT 0 NOT NULL, available_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL, PRIMARY KEY(owner_hash,school_id,revision))");
            s.execute("CREATE TABLE IF NOT EXISTS school_push_test_requests (owner_hash VARCHAR(64) PRIMARY KEY REFERENCES school_push_subscriptions(owner_hash) ON DELETE CASCADE, requested_hour BIGINT NOT NULL)");
            s.execute("CREATE INDEX IF NOT EXISTS school_push_choices_school_idx ON school_push_choices(school_id)");
            KeyPairGenerator generator = KeyPairGenerator.getInstance("EC", "BC");
            generator.initialize(new ECGenParameterSpec("secp256r1"));
            KeyPair generated = generator.generateKeyPair();
            try (PreparedStatement q = c.prepareStatement("INSERT INTO school_push_identity(id,public_key,private_key) VALUES(1,?,?) ON CONFLICT(id) DO NOTHING")) {
                q.setString(1, Base64.getEncoder().encodeToString(generated.getPublic().getEncoded()));
                q.setString(2, Base64.getEncoder().encodeToString(generated.getPrivate().getEncoded())); q.executeUpdate();
            }
            try (ResultSet r = s.executeQuery("SELECT public_key,private_key FROM school_push_identity WHERE id=1")) {
                r.next(); KeyFactory factory = KeyFactory.getInstance("EC", "BC");
                keys = new KeyPair(factory.generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(r.getString(1)))),
                        factory.generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(r.getString(2)))));
            }
        }
        initialized = true; return keys;
    }

    private void lock(Connection c) throws SQLException {
        try (Statement q = c.createStatement(); ResultSet r = q.executeQuery("SELECT id FROM school_push_identity WHERE id=1 FOR UPDATE")) { r.next(); }
    }
    static String hash(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch (GeneralSecurityException impossible) { throw new IllegalStateException(impossible); }
    }
    static String fingerprint(SchoolV2 school) throws Exception {
        JsonNode row = JSON.valueToTree(school);
        var facts = JSON.createObjectNode();
        for (String field : List.of("id", "schoolName", "category", "targetAdmissionYear", "capacity", "examDates", "subjects", "alternateSubjects", "interview", "englishQualificationBenefit", "notes", "infoLink")) facts.set(field, row.path(field));
        // The reference publication/check date is not a change in the score itself.
        var scores = JSON.createArrayNode();
        for (var entry : row.path("deviationReference").path("entries")) {
            var score = JSON.createObjectNode();
            for (String field : List.of("sex", "value", "examLabel", "date", "subjectLabel")) score.set(field, entry.path(field));
            scores.add(score);
        }
        facts.set("scores", scores);
        var results = row.path("admissionResults").path("entries");
        if (results.isArray() && !results.isEmpty()) facts.set("admissionResults", results);
        var officialResults = row.path("officialAdmissionResults").path("entries");
        if (officialResults.isArray() && !officialResults.isEmpty()) facts.set("officialAdmissionResults", officialResults);
        var referenceCapacity = row.path("referenceFacts").path("capacity");
        if (referenceCapacity.isTextual() && !referenceCapacity.asText().isBlank()) facts.set("referenceCapacity", referenceCapacity);
        return hash(JSON.writeValueAsString(facts));
    }

    /** Initial deployment creates only a baseline. Subsequent published fact changes enqueue once. */
    void observe(List<SchoolV2> schools) throws Exception {
        initialize();
        try (Connection c = connections.open()) {
            c.setAutoCommit(false);
            try {
                lock(c);
                Map<Long,String> previousValues=new HashMap<>(); Map<Long,Long> revisions=new HashMap<>();
                try(Statement q=c.createStatement();ResultSet r=q.executeQuery("SELECT school_id,fingerprint,revision FROM school_push_snapshots")) {
                    while(r.next()) { previousValues.put(r.getLong(1),r.getString(2));revisions.put(r.getLong(1),r.getLong(3)); }
                }
                try (PreparedStatement snapshot = c.prepareStatement("INSERT INTO school_push_snapshots(school_id,fingerprint,revision) VALUES(?,?,?) ON CONFLICT(school_id) DO UPDATE SET fingerprint=EXCLUDED.fingerprint,revision=EXCLUDED.revision")) {
                for (SchoolV2 school : schools) {
                    String fingerprint = fingerprint(school), previous = previousValues.get(school.id); long revision = revisions.getOrDefault(school.id,0L);
                    if (fingerprint.equals(previous)) continue;
                    long next = revision + 1;
                    if (previous != null) {
                        String payload = JSON.writeValueAsString(Map.of("title", "学校情報ライブラリ", "body", "ID＝" + school.id + " " + school.schoolName + "の公開情報が更新されました。", "url", "/schools-v2-table#school-" + school.id, "tag", "school-" + school.id + "-" + next));
                        try (PreparedStatement q = c.prepareStatement("INSERT INTO school_push_queue(owner_hash,school_id,revision,payload) SELECT owner_hash,school_id,?,? FROM school_push_choices WHERE school_id=?")) {
                            q.setLong(1,next); q.setString(2,payload); q.setLong(3,school.id); q.executeUpdate();
                        }
                    }
                    snapshot.setLong(1,school.id); snapshot.setString(2,fingerprint); snapshot.setLong(3,next); snapshot.addBatch();
                }
                snapshot.executeBatch();
                }
                c.commit();
            } catch (Exception failure) { c.rollback(); throw failure; }
        }
    }

    List<Long> choices(String token) throws Exception {
        initialize(); var result = new ArrayList<Long>();
        try (Connection c=connections.open(); PreparedStatement q=c.prepareStatement("SELECT school_id FROM school_push_choices WHERE owner_hash=? ORDER BY school_id")) {
            q.setString(1,hash(token)); try (ResultSet r=q.executeQuery()) { while(r.next()) result.add(r.getLong(1)); }
        }
        return result;
    }

    void save(String token, String endpoint, String p256dh, String auth, Set<Long> ids) throws Exception {
        initialize(); String owner=hash(token);
        try (Connection c=connections.open()) {
            c.setAutoCommit(false);
            try {
                lock(c); boolean exists;
                try (PreparedStatement q=c.prepareStatement("SELECT owner_hash FROM school_push_subscriptions WHERE endpoint_hash=?")) {
                    q.setString(1,hash(endpoint)); try(ResultSet r=q.executeQuery()) { if(r.next() && !owner.equals(r.getString(1))) throw new IllegalArgumentException("通知先が別の登録に紐づいています。この端末の通知を一度解除して登録し直してください。"); }
                }
                try (PreparedStatement q=c.prepareStatement("SELECT owner_hash FROM school_push_subscriptions WHERE owner_hash=?")) {
                    q.setString(1,owner); try(ResultSet r=q.executeQuery()) { exists=r.next(); }
                }
                if (!exists) try(Statement q=c.createStatement(); ResultSet r=q.executeQuery("SELECT COUNT(*) FROM school_push_subscriptions")) {
                    r.next(); if(r.getInt(1)>=MAX_SUBSCRIPTIONS) throw new IllegalArgumentException("無料運用の登録上限に達しています。");
                }
                try(PreparedStatement q=c.prepareStatement("INSERT INTO school_push_subscriptions(owner_hash,endpoint_hash,endpoint,p256dh,auth) VALUES(?,?,?,?,?) ON CONFLICT(owner_hash) DO UPDATE SET endpoint_hash=EXCLUDED.endpoint_hash,endpoint=EXCLUDED.endpoint,p256dh=EXCLUDED.p256dh,auth=EXCLUDED.auth,touched=CURRENT_TIMESTAMP")) {
                    q.setString(1,owner);q.setString(2,hash(endpoint));q.setString(3,endpoint);q.setString(4,p256dh);q.setString(5,auth);q.executeUpdate();
                }
                try(PreparedStatement q=c.prepareStatement("DELETE FROM school_push_choices WHERE owner_hash=?")) { q.setString(1,owner);q.executeUpdate(); }
                try(PreparedStatement q=c.prepareStatement("INSERT INTO school_push_choices(owner_hash,school_id) VALUES(?,?)")) {
                    for(long id:ids) { q.setString(1,owner);q.setLong(2,id);q.addBatch(); } q.executeBatch();
                }
                try(PreparedStatement q=c.prepareStatement("DELETE FROM school_push_queue WHERE owner_hash=? AND school_id NOT IN (SELECT school_id FROM school_push_choices WHERE owner_hash=?)")) { q.setString(1,owner);q.setString(2,owner);q.executeUpdate(); }
                c.commit();
            } catch(Exception failure) { c.rollback();throw failure; }
        }
    }
    void remove(String token) throws Exception {
        initialize(); try(Connection c=connections.open()) {
            c.setAutoCommit(false);lock(c);
            try(PreparedStatement q=c.prepareStatement("DELETE FROM school_push_subscriptions WHERE owner_hash=?")) { q.setString(1,hash(token));q.executeUpdate(); }
            c.commit();
        }
    }
    void queueTest(String token) throws Exception {
        initialize();String owner=hash(token);long hour=Instant.now().getEpochSecond()/3600;
        try(Connection c=connections.open()) {
            c.setAutoCommit(false);
            try {
                lock(c);
                try(PreparedStatement q=c.prepareStatement("SELECT owner_hash FROM school_push_subscriptions WHERE owner_hash=?")) {
                    q.setString(1,owner);try(ResultSet r=q.executeQuery()) { if(!r.next()) throw new IllegalArgumentException("先に学校を選んで通知を登録してください。"); }
                }
                try(PreparedStatement q=c.prepareStatement("SELECT requested_hour FROM school_push_test_requests WHERE owner_hash=?")) {
                    q.setString(1,owner);try(ResultSet r=q.executeQuery()) { if(r.next() && r.getLong(1)>=hour) throw new IllegalArgumentException("テスト通知は1時間に1回までです。しばらくお待ちください。"); }
                }
                try(PreparedStatement q=c.prepareStatement("INSERT INTO school_push_test_requests(owner_hash,requested_hour) VALUES(?,?) ON CONFLICT(owner_hash) DO UPDATE SET requested_hour=EXCLUDED.requested_hour")) { q.setString(1,owner);q.setLong(2,hour);q.executeUpdate(); }
                String payload=JSON.writeValueAsString(Map.of("title","学校情報ライブラリ：テスト通知","body","この端末で更新通知を受け取れます。学校情報の変更通知ではありません。","url","/schools-v2-table","tag","school-push-test-"+hour));
                try(PreparedStatement q=c.prepareStatement("INSERT INTO school_push_queue(owner_hash,school_id,revision,payload) VALUES(?,0,?,?)")) { q.setString(1,owner);q.setLong(2,hour);q.setString(3,payload);q.executeUpdate(); }
                c.commit();
            } catch(Exception failure) { c.rollback();throw failure; }
        }
    }
    record Delivery(String owner, long school, long revision, String payload, String endpoint, String p256dh, String auth, int attempts) { }
    Delivery claim() throws Exception {
        initialize();
        try(Connection c=connections.open()) {
            c.setAutoCommit(false);
            try(Statement q=c.createStatement(); ResultSet r=q.executeQuery("SELECT q.owner_hash,q.school_id,q.revision,q.payload,s.endpoint,s.p256dh,s.auth,q.attempts FROM school_push_queue q JOIN school_push_subscriptions s ON s.owner_hash=q.owner_hash WHERE q.available_at<=CURRENT_TIMESTAMP AND q.attempts<5 ORDER BY q.available_at LIMIT 1 FOR UPDATE OF q SKIP LOCKED")) {
                if(!r.next()) { c.commit();return null; }
                var item=new Delivery(r.getString(1),r.getLong(2),r.getLong(3),r.getString(4),r.getString(5),r.getString(6),r.getString(7),r.getInt(8)+1);
                try(PreparedStatement update=c.prepareStatement("UPDATE school_push_queue SET attempts=attempts+1,available_at=? WHERE owner_hash=? AND school_id=? AND revision=?")) {
                    update.setObject(1,OffsetDateTime.now(ZoneOffset.UTC).plusMinutes(10));update.setString(2,item.owner());update.setLong(3,item.school());update.setLong(4,item.revision());update.executeUpdate();
                }
                c.commit();return item;
            }
        }
    }
    void complete(Delivery item, int status) throws Exception {
        try(Connection c=connections.open()) {
            if(status==404 || status==410) {
                try(PreparedStatement q=c.prepareStatement("DELETE FROM school_push_subscriptions WHERE owner_hash=? AND endpoint=?")) { q.setString(1,item.owner());q.setString(2,item.endpoint());q.executeUpdate(); }
            } else if(status>=200 && status<300 || item.attempts()>=5 || status>=400 && status<500 && status!=429 && status!=408) {
                try(PreparedStatement q=c.prepareStatement("DELETE FROM school_push_queue WHERE owner_hash=? AND school_id=? AND revision=?")) { q.setString(1,item.owner());q.setLong(2,item.school());q.setLong(3,item.revision());q.executeUpdate(); }
            }
            // Transient failures retain the durable queue and its lease; retried on the next wake.
        }
    }
    void cleanup() throws Exception {
        try(Connection c=connections.open();Statement q=c.createStatement()) {
            q.executeUpdate("DELETE FROM school_push_queue WHERE attempts>=5 AND available_at<CURRENT_TIMESTAMP");
            try(PreparedStatement s=c.prepareStatement("DELETE FROM school_push_subscriptions WHERE touched<?")) { s.setObject(1,OffsetDateTime.now(ZoneOffset.UTC).minusDays(180));s.executeUpdate(); }
        }
    }
}
