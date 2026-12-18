package app;

import com.mongodb.MongoException;
import com.mongodb.MongoWriteException;
import com.mongodb.client.MongoCollection;
import java.time.*;
import java.util.*;
import org.bson.Document;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static com.mongodb.client.model.Filters.*;

@SpringBootApplication
@RestController
public class StudyPair {
    public static void main(String[] args) {
        SpringApplication.run(StudyPair.class, args);
    }

    private final MongoCollection<Document> entries;
    private final Accounts accounts;

    public StudyPair(MongoTemplate mongo, Accounts accounts) {
        entries = mongo.getCollection("study_entries");
        this.accounts = accounts;
    }

    @PostMapping(value="/api/account/login", headers="X-StudyPair", consumes="application/json")
    public Map<String,Object> login(@RequestBody Accounts.Login login, HttpServletRequest req, HttpServletResponse res) {
        int me = accounts.authenticate(login,req,res);
        long start = System.nanoTime();
        var result = snapshot(me);
        res.addHeader("Server-Timing","progress;dur="+Accounts.elapsed(start));
        return result;
    }

    @GetMapping("/api/study")
    public Map<String,Object> read(HttpServletRequest request, HttpServletResponse response) {
        response.setHeader("Cache-Control","no-store");
        return snapshot(accounts.user(request));
    }

    private Map<String,Object> snapshot(int me) {
        var db = new TreeMap<String,Object>();
        for (Document entry : entries.find().batchSize(500))
            db.put(entry.getString("_id"), List.of(entry.get("revision"),entry.getString("value")));
        return Map.of("me",me,"db",db);
    }

    public record Edit(String key, String value, long revision) {}
    static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    static void validate(Edit e, int me) {
        String k = e.key(), v = e.value();
        if (k == null || v == null || e.revision() < 0 || v.length() > 1500)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        var today = LocalDate.now(INDIA).toString();
        if (k.matches("[dn][01]_([0-9]|[1-3][0-9]|4[0-5])")) {
            if (k.charAt(1)-'0' != me) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
            if (k.startsWith("n") || v.isEmpty() || v.equals(today)) return;
        }
        if (k.equals("pick"+today) && v.matches("[0-9]|[1-3][0-9]|4[0-5]")) return;
        if (k.matches("task([0-5]|[1-9][0-9]{12})") &&
            (v.isEmpty() || v.matches("[01][01b].{1,200}"))) return;
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
    }

    @PutMapping("/api/study")
    public Map<String,Long> write(HttpServletRequest request,
                                  @RequestBody Edit e) {
        int me = accounts.user(request);
        if (!Integer.toString(me).equals(request.getHeader("X-StudyPair")))
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        validate(e,me);
        long version = e.revision()+1;
        var doc = new Document("_id",e.key()).append("value",e.value()).append("revision",version);
        // A stale browser cannot silently overwrite a newer change to the same item.
        if (e.revision()==0) {
            try { entries.insertOne(doc); }
            catch (MongoWriteException ex) {
                if (ex.getCode()!=11000) throw ex;
                throw new ResponseStatusException(HttpStatus.CONFLICT);
            }
        } else if (entries.replaceOne(and(eq("_id",e.key()),eq("revision",e.revision())),doc)
                          .getMatchedCount()==0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        }
        return Map.of("revision",version);
    }

    @ExceptionHandler(MongoException.class)
    @ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
    public Map<String,String> unavailable() {
        return Map.of("error","Database unavailable");
    }
}
