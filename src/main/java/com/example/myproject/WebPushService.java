package com.example.myproject;

import com.fasterxml.jackson.databind.JsonNode;
import io.helidon.http.HeaderNames;
import io.helidon.webserver.http.*;
import nl.martijndwars.webpush.PushService;
import nl.martijndwars.webpush.Notification;
import nl.martijndwars.webpush.Encoding;
import nl.martijndwars.webpush.Utils;
import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.bouncycastle.jce.interfaces.ECPublicKey;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.sql.DriverManager;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import java.util.logging.Logger;

/** Standards-based Web Push: no paid provider or third-party account needed. */
final class WebPushService {
    private static final Logger LOG=Logger.getLogger(WebPushService.class.getName());
    private final WebPushStore store;
    private final Supplier<List<SchoolV2>> schools;
    private final String origin;
    private final ScheduledExecutorService worker=Executors.newSingleThreadScheduledExecutor(r -> { Thread t=new Thread(r,"school-push");t.setDaemon(true);return t; });
    private final AtomicBoolean queued=new AtomicBoolean();
    // Do not initialize the JDK TLS/HTTP stack while Helidon is building routes.
    private volatile HttpClient http;
    private synchronized HttpClient client() {
        if(http==null) http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).followRedirects(HttpClient.Redirect.NEVER).build();
        return http;
    }
    WebPushService(WebPushStore store,Supplier<List<SchoolV2>> schools,String origin) { this.store=store;this.schools=schools;this.origin=origin; }
    static void installCrypto() { if(Security.getProvider("BC")==null) Security.addProvider(new BouncyCastleProvider()); }
    static WebPushService fromEnvironment(Supplier<List<SchoolV2>> schools) {
        WebPushStore store;
        String url=System.getenv("ANALYTICS_DATABASE_URL");
        if(url==null || url.isBlank()) url=System.getenv("DATABASE_URL");
        try {
            var settings=PageViewStore.parsePostgres(url==null?"":url);
            store=new WebPushStore(() -> DriverManager.getConnection(settings.url(),settings.properties()));
        } catch(RuntimeException unavailable) { store=new WebPushStore(null); }
        String origin=System.getenv().getOrDefault("PUSH_PUBLIC_ORIGIN","https://helidon-school-app.onrender.com");
        return new WebPushService(store,schools,origin);
    }
    void start() {
        if(!store.configured()) return;
        worker.schedule(this::processSafely,30,TimeUnit.SECONDS);
        // Let Neon scale to zero. Render startup also checks immediately after every deployment.
        worker.scheduleWithFixedDelay(this::processSafely,6,6,TimeUnit.HOURS);
    }
    void kick() {
        if(store.configured() && queued.compareAndSet(false,true)) worker.schedule(() -> {
            try { processSafely(); } finally { queued.set(false); }
        },3,TimeUnit.SECONDS);
    }
    void processSafely() {
        try { store.observe(schools.get());store.cleanup();drain(this::send); }
        catch(Exception failure) { LOG.warning("School push processing unavailable; durable queue retained. No subscription details logged."); }
    }
    @FunctionalInterface interface Sender { int send(WebPushStore.Delivery item) throws Exception; }
    void drain(Sender sender) throws Exception {
        // A finite batch prevents runaway work on a free instance; queued work remains durable.
        boolean retryNeeded=false;
        for(int i=0;i<1000;i++) {
            var item=store.claim(); if(item==null) {
                if(retryNeeded) worker.schedule(this::processSafely,10,TimeUnit.MINUTES);
                return;
            }
            int status;
            try { status=sender.send(item); }
            catch(Exception failure) { status=503; }
            store.complete(item,status);
            if((status>=500 || status==429 || status==408) && item.attempts()<5) retryNeeded=true;
        }
        worker.schedule(this::processSafely,30,TimeUnit.SECONDS);
    }
    int send(WebPushStore.Delivery item) throws Exception {
        validateEndpoint(item.endpoint());
        var push=new SignedPush(store.initialize(),origin);
        var notification=new Notification(item.endpoint(),item.p256dh(),item.auth(),item.payload().getBytes(StandardCharsets.UTF_8),86400);
        var prepared=push.prepare(notification);
        var request=HttpRequest.newBuilder(URI.create(prepared.getUrl())).timeout(Duration.ofSeconds(12));
        prepared.getHeaders().forEach(request::header);
        return client().send(request.POST(HttpRequest.BodyPublishers.ofByteArray(prepared.getBody())).build(),HttpResponse.BodyHandlers.discarding()).statusCode();
    }
    private static final class SignedPush extends PushService {
        SignedPush(KeyPair pair, String subject) { super(pair,subject); }
        nl.martijndwars.webpush.HttpRequest prepare(Notification notice) throws Exception { return prepareRequest(notice,Encoding.AES128GCM); }
    }
    static void validateEndpoint(String endpoint) {
        URI uri;
        try { uri=URI.create(endpoint); } catch(RuntimeException bad) { throw new IllegalArgumentException("通知先が不正です。"); }
        String host=uri.getHost();
        boolean allowed=host!=null && (host.equals("fcm.googleapis.com") || host.equals("updates.push.services.mozilla.com")
                || host.endsWith(".push.services.mozilla.com") || host.equals("web.push.apple.com")
                || host.endsWith(".notify.windows.com"));
        if(endpoint.length()>2048 || !"https".equals(uri.getScheme()) || !allowed || uri.getUserInfo()!=null || uri.getPort()!=-1 && uri.getPort()!=443 || uri.getFragment()!=null)
            throw new IllegalArgumentException("このブラウザーの通知先には対応していません。");
    }
    static void validateKeys(String p256dh,String auth) {
        try {
            byte[] publicKey=Base64.getUrlDecoder().decode(p256dh), secret=Base64.getUrlDecoder().decode(auth);
            if(publicKey.length!=65 || publicKey[0]!=4 || secret.length!=16) throw new IllegalArgumentException();
            installCrypto(); Utils.loadPublicKey(p256dh);
        } catch(Exception invalid) { throw new IllegalArgumentException("通知用の暗号鍵が不正です。"); }
    }
    static String token(ServerRequest req) {
        String header=req.headers().first(HeaderNames.AUTHORIZATION).orElse("");
        String token=header.startsWith("Bearer ")?header.substring(7):"";
        if(!token.matches("[A-Za-z0-9_-]{43}")) throw new IllegalArgumentException("このブラウザーの登録情報を確認できません。ページを再読み込みしてください。");
        return token;
    }
    private void guard(ServerRequest req) {
        if(!"1".equals(req.headers().first(HeaderNames.create("X-School-Push")).orElse(""))) throw new IllegalArgumentException("Invalid request");
        String from=req.headers().first(HeaderNames.ORIGIN).orElse("");
        if(!from.isEmpty() && !origin.equals(from)) throw new IllegalArgumentException("別サイトからの登録はできません。");
        if("cross-site".equals(req.headers().first(HeaderNames.create("Sec-Fetch-Site")).orElse(""))) throw new IllegalArgumentException("Invalid origin");
    }
    void register(HttpRouting.Builder routing) {
        LOG.info("School Web Push routes registered; network initialization is deferred.");
        Map<String,String> files=Map.of("/push/push.js","push.js","/push/push.css","push.css","/school-push-sw.js","sw.js","/school.webmanifest","manifest.json","/push/icon.svg","icon.svg");
        files.forEach((path,file) -> routing.get(path,(req,res) -> {
            res.header("Content-Type",file.endsWith(".js")?"text/javascript; charset=UTF-8":file.endsWith(".css")?"text/css; charset=UTF-8":file.endsWith(".svg")?"image/svg+xml":"application/manifest+json");
            res.header("Cache-Control","no-cache");res.header("X-Content-Type-Options","nosniff");
            try(var input=WebPushService.class.getResourceAsStream("/push/"+file)) { if(input==null) res.status(404).send();else res.send(input.readAllBytes()); }
        }));
        routing.get("/api/push/config",(req,res) -> handle(req,res,() -> {
            KeyPair pair=store.initialize();
            String publicKey=Base64.getUrlEncoder().withoutPadding().encodeToString(((ECPublicKey)pair.getPublic()).getQ().getEncoded(false));
            return Map.of("publicKey",publicKey,"schools",schools.get().stream().map(s -> Map.of("id",s.id,"name",s.schoolName,"category",s.category==null?"":s.category)).toList());
        }));
        routing.get("/api/push/subscription",(req,res) -> handle(req,res,() -> { guard(req);return Map.of("schoolIds",store.choices(token(req))); }));
        routing.post("/api/push/subscription",(req,res) -> handle(req,res,() -> {
            guard(req);String token=token(req);
            byte[] bytes=req.content().inputStream().readNBytes(16385);
            if(bytes.length>16384) throw new IllegalArgumentException("登録データが大きすぎます。");
            JsonNode body=WebPushStore.JSON.readTree(bytes);
            if(body==null || !body.path("schoolIds").isArray() || body.path("schoolIds").size()>110) throw new IllegalArgumentException("学校IDを選んでください。");
            var current=schools.get();Set<Long> valid=new HashSet<>();current.forEach(s -> valid.add(s.id));
            Set<Long> ids=new TreeSet<>();for(var id:body.path("schoolIds")) {
                if(!id.isIntegralNumber() || !valid.contains(id.asLong())) throw new IllegalArgumentException("存在しない学校IDです。");ids.add(id.asLong());
            }
            if(ids.isEmpty()) { store.remove(token);return Map.of("schoolIds",List.of()); }
            JsonNode sub=body.path("subscription");String endpoint=sub.path("endpoint").asText("");
            String pub=sub.path("keys").path("p256dh").asText(""), auth=sub.path("keys").path("auth").asText("");
            validateEndpoint(endpoint);validateKeys(pub,auth);
            store.observe(current);store.save(token,endpoint,pub,auth,ids);kick();
            return Map.of("schoolIds",ids);
        }));
        routing.post("/api/push/test",(req,res) -> handle(req,res,() -> { guard(req);store.queueTest(token(req));kick();return Map.of("queued",true); }));
        routing.delete("/api/push/subscription",(req,res) -> handle(req,res,() -> { guard(req);store.remove(token(req));return Map.of("schoolIds",List.of()); }));
    }
    @FunctionalInterface private interface Action { Object run() throws Exception; }
    private void handle(ServerRequest req,ServerResponse res,Action action) throws Exception {
        res.header("Content-Type","application/json; charset=UTF-8");res.header("Cache-Control","no-store");res.header("X-Content-Type-Options","nosniff");
        try { res.send(WebPushStore.JSON.writeValueAsString(action.run())); }
        catch(IllegalArgumentException invalid) { res.status(400).send(WebPushStore.JSON.writeValueAsString(Map.of("error",invalid.getMessage()))); }
        catch(Exception unavailable) { res.status(503).send("{\"error\":\"更新通知を利用できません。時間をおいて再度お試しください。\"}"); }
    }
}
