package com.example.myproject;

import org.junit.jupiter.api.Test;
import java.sql.*;
import java.util.*;
import java.security.*;
import org.bouncycastle.jce.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class WebPushTest {
    static final String OWNER="A".repeat(43), OTHER="B".repeat(43);
    static final String ENDPOINT="https://fcm.googleapis.com/wp/test-not-a-real-subscription";
    static String publicKey() throws Exception {
        WebPushService.installCrypto();var generator=KeyPairGenerator.getInstance("EC","BC");generator.initialize(new ECGenParameterSpec("secp256r1"));
        return Base64.getUrlEncoder().withoutPadding().encodeToString(((ECPublicKey)generator.generateKeyPair().getPublic()).getQ().getEncoded(false));
    }
    static SchoolV2 school(long id) {
        var s=new SchoolV2();s.id=id;s.schoolName="学校"+id;s.targetAdmissionYear=2027;s.capacity="30名";s.examDates="2027-02-01";return s;
    }
    @Test void onlyChangesToPublishedFactsTriggerNotifications() throws Exception {
        var school=school(98);String before=WebPushStore.fingerprint(school);
        school.lastRetrievedAt="2026-12-02T00:00:00Z";school.verifiedAt="2026-12-02T00:00:00Z";school.verificationNote="資料を再取得しました";
        school.fieldVerification=Map.of("examDates",WebPushStore.JSON.readTree("{\"verifiedAt\":\"2026-12-02\"}"));
        assertEquals(before,WebPushStore.fingerprint(school));
        school.capacity="31名";assertNotEquals(before,WebPushStore.fingerprint(school));
        String changed=WebPushStore.fingerprint(school);school.examDates="2027-02-02";assertNotEquals(changed,WebPushStore.fingerprint(school));
    }
    @Test void endpointsCannotTargetInternalServersOrRedirectors() throws Exception {
        for(String endpoint:List.of(ENDPOINT,"https://updates.push.services.mozilla.com/wpush/v2/token","https://web.push.apple.com/token")) assertDoesNotThrow(() -> WebPushService.validateEndpoint(endpoint));
        for(String endpoint:List.of("http://fcm.googleapis.com/token","https://127.0.0.1/token","https://169.254.169.254/metadata","https://fcm.googleapis.com.evil.example/token","https://fcm.googleapis.com@evil.example/token","https://fcm.googleapis.com:8443/token","https://evil.example/")) assertThrows(IllegalArgumentException.class,() -> WebPushService.validateEndpoint(endpoint));
        assertDoesNotThrow(() -> WebPushService.validateKeys(publicKey(),"A".repeat(22)));
        assertThrows(IllegalArgumentException.class,() -> WebPushService.validateKeys("A".repeat(87),"A".repeat(22)));
    }
    @Test void sendsEncryptedPayloadWithSignedVapidIdentity() throws Exception {
        WebPushService.installCrypto();var generator=KeyPairGenerator.getInstance("EC","BC");generator.initialize(new ECGenParameterSpec("secp256r1"));
        var identity=generator.generateKeyPair();
        class PreparedPush extends nl.martijndwars.webpush.PushService {
            PreparedPush() { super(identity,"https://helidon-school-app.onrender.com"); }
            nl.martijndwars.webpush.HttpRequest prepare() throws Exception {
                return prepareRequest(new nl.martijndwars.webpush.Notification(ENDPOINT,publicKey(),"A".repeat(22),"test-school-notice"),nl.martijndwars.webpush.Encoding.AES128GCM);
            }
        }
        var request=new PreparedPush().prepare();
        assertEquals(ENDPOINT,request.getUrl());
        assertEquals("aes128gcm",request.getHeaders().get("Content-Encoding"));
        assertTrue(request.getBody().length>80);assertFalse(new String(request.getBody(),java.nio.charset.StandardCharsets.UTF_8).contains("test-school-notice"));
        String authorization=request.getHeaders().get("Authorization");assertTrue(authorization.startsWith("vapid t="));
        String jwt=authorization.substring("vapid t=".length()).split(",")[0];
        var signature=new org.jose4j.jws.JsonWebSignature();signature.setCompactSerialization(jwt);signature.setKey(identity.getPublic());assertTrue(signature.verifySignature());
        var claims=WebPushStore.JSON.readTree(signature.getPayload());assertEquals("https://fcm.googleapis.com",claims.path("aud").asText());
    }
    @FunctionalInterface interface Scenario { void run(PageViewStore.Connections connections) throws Exception; }
    static void postgres(Scenario scenario) throws Exception {
        String url=System.getenv("TEST_ANALYTICS_DATABASE_URL");assumeTrue(url!=null && !url.isBlank(),"PostgreSQL integration URL not configured");
        var settings=PageViewStore.parsePostgres(url);String schema="test_push_"+UUID.randomUUID().toString().replace("-","");
        try(Connection c=DriverManager.getConnection(settings.url(),settings.properties());Statement q=c.createStatement()) {
            q.execute("CREATE SCHEMA "+schema);
            try {
                scenario.run(() -> { var isolated=DriverManager.getConnection(settings.url(),settings.properties());isolated.setSchema(schema);return isolated; });
            } finally { q.execute("DROP SCHEMA "+schema+" CASCADE"); }
        }
    }
    @Test void persistenceSchoolSelectionDeduplicationAndUnsubscribe() throws Exception {
        postgres(connections -> {
            var store=new WebPushStore(connections);var a=school(98);var b=school(1);var schools=List.of(a,b);
            var key=store.initialize().getPublic().getEncoded();store.observe(schools);assertNull(store.claim()); // No mass historical alert.
            store.save(OWNER,ENDPOINT,publicKey(),"A".repeat(22),Set.of(98L));
            store.save(OTHER,ENDPOINT+"-other",publicKey(),"B".repeat(22),Set.of(1L));
            assertThrows(IllegalArgumentException.class,() -> store.save(OTHER,ENDPOINT,publicKey(),"A".repeat(22),Set.of(98L)));
            var restarted=new WebPushStore(connections);assertArrayEquals(key,restarted.initialize().getPublic().getEncoded());assertEquals(List.of(98L),restarted.choices(OWNER));
            a.lastRetrievedAt="2026-12-02";restarted.observe(schools);assertNull(restarted.claim());
            a.capacity="32名";restarted.observe(schools);restarted.observe(schools);
            var delivery=restarted.claim();assertNotNull(delivery);assertEquals(98,delivery.school());assertEquals(WebPushStore.hash(OWNER),delivery.owner());assertTrue(delivery.payload().contains("#school-98"));
            assertNull(restarted.claim());restarted.complete(delivery,201);assertNull(restarted.claim());
            a.capacity="33名";restarted.observe(schools);restarted.save(OWNER,ENDPOINT,publicKey(),"A".repeat(22),Set.of(1L));assertNull(restarted.claim());
            restarted.queueTest(OWNER);
            assertThrows(IllegalArgumentException.class,() -> restarted.queueTest(OWNER));
            var test=restarted.claim();assertEquals(0,test.school());assertTrue(test.payload().contains("テスト通知"));restarted.complete(test,201);
            b.capacity="34名";restarted.observe(schools);restarted.remove(OWNER);assertTrue(restarted.choices(OWNER).isEmpty());
            var other=restarted.claim();assertNotNull(other);assertEquals(WebPushStore.hash(OTHER),other.owner());restarted.complete(other,410);assertTrue(restarted.choices(OTHER).isEmpty());assertNull(restarted.claim());
        });
    }
    @Test void retriesSurviveRestartAndSuccessfulDeliveryIsRemoved() throws Exception {
        postgres(connections -> {
            var store=new WebPushStore(connections);var school=school(98);store.observe(List.of(school));store.save(OWNER,ENDPOINT,publicKey(),"A".repeat(22),Set.of(98L));
            school.capacity="40名";store.observe(List.of(school));var delivery=store.claim();store.complete(delivery,503);
            assertNull(store.claim()); // Lease prevents immediate duplicate send.
            try(Connection c=connections.open();Statement q=c.createStatement()) { q.executeUpdate("UPDATE school_push_queue SET available_at=CURRENT_TIMESTAMP"); }
            var restarted=new WebPushStore(connections);var retry=restarted.claim();assertEquals(2,retry.attempts());assertEquals(delivery.payload(),retry.payload());restarted.complete(retry,201);assertNull(restarted.claim());
        });
    }
}
