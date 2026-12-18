package app;

import com.mongodb.*;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.IndexOptions;
import jakarta.servlet.http.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import org.bson.Document;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import static com.mongodb.client.model.Filters.*;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api/account")
public class Accounts {
    private static final String COOKIE = "studypair_session";
    private static final SecureRandom RANDOM = new SecureRandom();
    private final MongoCollection<Document> users, sessions;
    private final Environment env;
    private final boolean secure;
    private volatile boolean indexReady;
    private final ArrayDeque<Long> attempts = new ArrayDeque<>();

    public Accounts(MongoTemplate mongo, Environment env,
                    @Value("${STUDYPAIR_SECURE_COOKIE:true}") boolean secure) {
        users = mongo.getCollection("study_users");
        sessions = mongo.getCollection("study_sessions");
        this.env = env;
        this.secure = secure;
    }

    public record Login(String username, String password, boolean remember) {}
    public record Change(String current, String password) {}

    private static String random() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String digest(String value) {
        try {
            byte[] bytes = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(bytes);
        } catch (GeneralSecurityException ex) { throw new IllegalStateException(ex); }
    }

    private static boolean same(String a, String b) {
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }

    static String hash(String password, String salt) {
        var key = new PBEKeySpec(password.toCharArray(), Base64.getUrlDecoder().decode(salt), 600000, 256);
        try {
            return Base64.getEncoder().encodeToString(
                SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(key).getEncoded());
        } catch (GeneralSecurityException ex) { throw new IllegalStateException(ex); }
        finally { key.clearPassword(); }
    }

    private static Document account(int id, String password) {
        String salt = random();
        return new Document("_id",id).append("salt",salt).append("hash",hash(password,salt))
            .append("version",random());
    }

    private static void verify(Document user, String password) {
        if (password == null || password.length() > 128 ||
            !same(user.getString("hash"),hash(password,user.getString("salt"))))
            throw new ResponseStatusException(UNAUTHORIZED);
    }

    private String initial(String name) {
        String value = env.getProperty(name + "_PASSWORD");
        return value == null ? env.getProperty(name + "_KEY","") : value;
    }

    // Bound password hashing work on the small, two-user server.
    private synchronized void throttle() {
        long now = System.currentTimeMillis();
        while (!attempts.isEmpty() && attempts.peekFirst() <= now-60000) attempts.removeFirst();
        if (attempts.size() >= 12) throw new ResponseStatusException(TOO_MANY_REQUESTS);
        attempts.addLast(now);
    }

    private static String sessionId(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies != null) for (Cookie cookie : cookies)
            if (COOKIE.equals(cookie.getName())) return digest(cookie.getValue());
        return "";
    }

    private void cookie(HttpServletResponse response, String value, long seconds) {
        var cookie = ResponseCookie.from(COOKIE,value).path("/").httpOnly(true)
            .secure(secure).sameSite("Lax").maxAge(seconds).build();
        response.addHeader(HttpHeaders.SET_COOKIE,cookie.toString());
        response.setHeader(HttpHeaders.CACHE_CONTROL,"no-store");
    }

    int user(HttpServletRequest request) {
        String id = sessionId(request);
        if (id.isEmpty()) throw new ResponseStatusException(UNAUTHORIZED);
        Document session = sessions.find(and(eq("_id",id),gt("expires",new Date()))).first();
        if (session == null) throw new ResponseStatusException(UNAUTHORIZED);
        int me = session.getInteger("user");
        if (users.find(and(eq("_id",me),eq("version",session.getString("version")))).first()==null)
            throw new ResponseStatusException(UNAUTHORIZED);
        return me;
    }

    @PostMapping(value="/login", headers="X-StudyPair", consumes="application/json")
    public Map<String,Integer> login(@RequestBody Login login, HttpServletRequest req, HttpServletResponse res) {
        throttle();
        int me = "Gourav".equals(login.username()) ? 0 : "Sourav".equals(login.username()) ? 1 : -1;
        if (me < 0 || login.password()==null || login.password().length()>128)
            throw new ResponseStatusException(UNAUTHORIZED);
        Document user = users.find(eq("_id",me)).first();
        if (user == null) {
            String setup = initial(me == 0 ? "GOURAV" : "SOURAV");
            if (setup.isBlank() || setup.length()<12 || setup.length()>128 ||
                setup.equals(initial(me == 0 ? "SOURAV" : "GOURAV")))
                throw new ResponseStatusException(PRECONDITION_REQUIRED);
            if (!same(digest(setup),digest(login.password()))) throw new ResponseStatusException(UNAUTHORIZED);
            user = account(me,login.password());
            try { users.insertOne(user); }
            catch (MongoWriteException ex) {
                if (ex.getCode()==11000) throw new ResponseStatusException(CONFLICT);
                throw ex;
            }
        } else verify(user,login.password());
        if (!indexReady) {
            sessions.createIndex(new Document("expires",1), new IndexOptions().expireAfter(0L,TimeUnit.SECONDS));
            indexReady = true;
        }
        long seconds = (login.remember() ? Duration.ofDays(30) : Duration.ofHours(12)).toSeconds();
        String token = random();
        sessions.deleteOne(eq("_id",sessionId(req)));
        sessions.insertOne(new Document("_id",digest(token)).append("user",me)
            .append("version",user.getString("version")).append("expires",Date.from(Instant.now().plusSeconds(seconds))));
        cookie(res,token,login.remember() ? seconds : -1);
        return Map.of("me",me);
    }

    @PostMapping(value="/password", headers="X-StudyPair", consumes="application/json")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void change(@RequestBody Change change, HttpServletRequest req, HttpServletResponse res) {
        int me = user(req);
        if (!Integer.toString(me).equals(req.getHeader("X-StudyPair")))
            throw new ResponseStatusException(UNAUTHORIZED);
        throttle();
        if (change.password()==null || change.password().isBlank() || change.password().length()<12 ||
            change.password().length()>128 || change.password().equals(change.current()))
            throw new ResponseStatusException(BAD_REQUEST);
        Document user = users.find(eq("_id",me)).first();
        if (user==null) throw new ResponseStatusException(UNAUTHORIZED);
        verify(user,change.current());
        if (users.replaceOne(and(eq("_id",me),eq("version",user.getString("version"))),
                account(me,change.password())).getMatchedCount()!=1) throw new ResponseStatusException(CONFLICT);
        cookie(res,"",0);
    }

    @PostMapping(value="/logout", headers="X-StudyPair")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(HttpServletRequest req, HttpServletResponse res) {
        sessions.deleteOne(eq("_id",sessionId(req)));
        cookie(res,"",0);
    }

    @ExceptionHandler(MongoException.class)
    @ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
    public void unavailable() {}
}
