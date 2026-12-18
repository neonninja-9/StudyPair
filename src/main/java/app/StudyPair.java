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

    private int editingProfile(HttpServletRequest request) {
        int me = accounts.user(request);
        if (!Integer.toString(me).equals(request.getHeader("X-StudyPair")))
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        return me;
    }

    public record Completion(Boolean completed, long revision, Integer focus) {}

    // The client supplies intent, never the owner or completion date.
    @PostMapping("/api/study/videos/{video}")
    public Map<String,Object> complete(HttpServletRequest request, @PathVariable("video") int video,
                                       @RequestBody Completion change) {
        int me = editingProfile(request);
        if (video < 0 || video >= 46 || change.completed()==null || change.revision()<0 ||
            (change.focus()!=null && (change.focus()<0 || change.focus()>=46)))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        String day = LocalDate.now(INDIA).toString();
        String key = "d"+me+"_"+video;
        String value = change.completed() ? day : "";
        long revision = change.revision()+1;
        if (!store(new Edit(key,value,change.revision()))) {
            // Another tab already updated the row, or a successful reply was lost.
            Document current = entries.find(eq("_id",key)).first();
            if (current==null) throw new ResponseStatusException(HttpStatus.CONFLICT);
            revision = ((Number)current.get("revision")).longValue();
            value = current.getString("value");
            boolean alreadyDone = !value.isEmpty();
            if (change.completed() != alreadyDone)
                throw new ResponseStatusException(HttpStatus.CONFLICT);
            return Map.of("revision",revision,"value",value);
        }
        if (change.completed() && change.focus()!=null) {
            // Both profiles can finish at once. Never replace an existing daily choice.
            try {
                store(new Edit("pick"+day,Integer.toString(change.focus()),0));
            } catch (MongoException ex) {
                // The completion is already committed. The shared focus is optional.
                System.getLogger(StudyPair.class.getName()).log(System.Logger.Level.WARNING,
                    "Completion saved but daily focus could not be initialized.");
            }
        }
        return Map.of("revision",revision,"value",value);
    }

    @PutMapping("/api/study")
    public Map<String,Long> write(HttpServletRequest request,
                                  @RequestBody Edit e) {
        validate(e,editingProfile(request));
        if (!store(e)) {
            Document current = entries.find(eq("_id",e.key())).first();
            if (current==null || !e.value().equals(current.getString("value")) ||
                ((Number)current.get("revision")).longValue()!=e.revision()+1)
                throw new ResponseStatusException(HttpStatus.CONFLICT);
        }
        return Map.of("revision",e.revision()+1);
    }

    private boolean store(Edit e) {
        long version = e.revision()+1;
        var doc = new Document("_id",e.key()).append("value",e.value()).append("revision",version);
        // A stale browser cannot silently overwrite a newer change to the same item.
        if (e.revision()==0) {
            try { entries.insertOne(doc); }
            catch (MongoWriteException ex) {
                if (ex.getCode()!=11000) throw ex;
                return false;
            }
        } else if (entries.replaceOne(and(eq("_id",e.key()),eq("revision",e.revision())),doc)
                          .getMatchedCount()==0) {
            return false;
        }
        return true;
    }

    @ExceptionHandler(MongoException.class)
    @ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
    public Map<String,String> unavailable() {
        return Map.of("error","Database unavailable");
    }
}
