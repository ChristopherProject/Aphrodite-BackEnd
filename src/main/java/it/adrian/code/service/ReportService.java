package it.adrian.code.service;

import com.mongodb.MongoWriteException;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;
import com.mongodb.client.model.Updates;
import it.adrian.code.config.AphroditeProperties;
import it.adrian.code.repository.*;
import it.adrian.code.util.TimeUtil;
import it.adrian.code.web.exception.ApiException;
import it.adrian.code.web.security.AuthenticatedUser;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Set;

import static com.mongodb.client.model.Filters.*;

@Service
public class ReportService {
    public record Subject(String author, String text, String media) {}
    private static final Set<String> REASONS = Set.of("spam", "abuse", "impersonation", "other");
    private final MongoCollection<Document> reports;
    private final UserRepository users;
    private final MessageRepository messages;
    private final GroupRepository groups;
    private final PostRepository posts;
    private final StoryRepository stories;
    private final AdminService admin;
    private final RateLimiter rate;
    private final AphroditeProperties props;

    public ReportService(MongoDatabase db, UserRepository users, MessageRepository messages, GroupRepository groups,
                         PostRepository posts, StoryRepository stories, AdminService admin, RateLimiter rate,
                         AphroditeProperties props) {
        this.users = users;
        this.messages = messages;
        this.groups = groups;
        this.posts = posts;
        this.stories = stories;
        this.admin = admin;
        this.rate = rate;
        this.props = props;
        this.reports = db.getCollection("moderation_reports");
        reports.createIndex(Indexes.ascending("status", "createdAt"));
        reports.createIndex(Indexes.ascending("reporter", "kind", "target", "context"),
                new IndexOptions().unique(true).partialFilterExpression(eq("status", "open")));
    }

    private static ApiException missing() { return ApiException.notFound("content no longer available"); }

    // Re-check the reporter's visibility when a moderator opens the case. Never
    // retain a private message, story or expiring attachment in the report itself.
    private Subject subject(String actor, String kind, String target, String context) {
        return switch (kind) {
            case "user" -> {
                var row = users.findById(target).orElseThrow(ReportService::missing);
                yield new Subject(target, row.getString("username"), null);
            }
            case "direct" -> {
                var row = messages.findDirectMessage(actor, context, target).orElseThrow(ReportService::missing);
                yield new Subject(row.getString("from"), row.getString("message"), null);
            }
            case "room" -> {
                if (groups.access(context, actor).isEmpty()) throw missing();
                var row = messages.findById(target).orElseThrow(ReportService::missing);
                boolean legacy = !row.containsKey("group_id") && context.equals(row.getString("to"))
                        && !users.existsById(context);
                if (!legacy && !context.equals(row.getString("group_id"))) throw missing();
                yield new Subject(row.getString("from"), row.getString("message"), null);
            }
            case "post" -> {
                var row = posts.findById(target).orElseThrow(ReportService::missing);
                yield new Subject(row.getString("author_id"), row.getString("content"), row.getString("media_url"));
            }
            case "comment" -> {
                var post = posts.findById(context).orElseThrow(ReportService::missing);
                var row = post.getList("comments", Document.class, List.of()).stream()
                        .filter(c -> target.equals(c.getString("comment_id"))).findFirst().orElseThrow(ReportService::missing);
                yield new Subject(row.getString("author_id"), row.getString("content"), null);
            }
            case "story" -> {
                var row = stories.findById(target).orElseThrow(ReportService::missing);
                String author = row.getString("user_id");
                if (row.getBoolean("removed", false) || ((Number) row.get("created_at")).longValue()
                        <= TimeUtil.nowSeconds() - props.getStoryTtlSeconds()
                        || users.messageRelationship(actor, author).filter(p -> p.mutual() && !p.blocked()).isEmpty()) {
                    throw missing();
                }
                yield new Subject(author, row.getString("caption"), StoryService.path(target));
            }
            default -> throw ApiException.badRequest("unknown report type");
        };
    }

    public void submit(String actor, String kind, String target, String context, String reason, String detail) {
        if (target.isBlank() || target.length() > 128 || context.length() > 128 || detail.length() > 600
                || !REASONS.contains(reason)) throw ApiException.badRequest("invalid report");
        if (!rate.tryAcquire("report:" + actor, 20, 60000)) throw ApiException.tooMany("try again later");
        if (!Set.of("comment","room","direct").contains(kind)) context = "";
        Subject item = subject(actor, kind, target, context);
        if (item.author() == null || actor.equals(item.author())) throw ApiException.badRequest("invalid author");
        Document row = new Document("_id", new ObjectId().toHexString()).append("reporter", actor)
                .append("kind", kind).append("target", target).append("context", context)
                .append("reason", reason).append("detail", detail.strip()).append("status", "open")
                .append("author", item.author()).append("createdAt", new Date());
        try {
            reports.insertOne(row);
        } catch (MongoWriteException duplicate) {
            if (duplicate.getError().getCode() != 11000) throw duplicate;
        }
    }

    public List<Document> queue(AuthenticatedUser reviewer) {
        admin.requireAdmin(reviewer);
        return reports.find(eq("status", "open")).sort(Indexes.ascending("createdAt")).limit(40).into(new ArrayList<>());
    }

    public Subject inspect(AuthenticatedUser reviewer, String id) {
        admin.requireAdmin(reviewer);
        var row = reports.find(and(eq("_id", id), eq("status", "open"))).first();
        if (row == null) throw missing();
        Subject result = subject(row.getString("reporter"), row.getString("kind"),
                row.getString("target"), row.getString("context"));
        if (!result.author().equals(row.getString("author"))) throw missing();
        if ("story".equals(row.getString("kind")))
            return new Subject(result.author(), result.text(), result.media() + "?review=" + id);
        return result;
    }

    public void close(AuthenticatedUser reviewer, String id, String decision) {
        admin.requireAdmin(reviewer);
        if (!Set.of("resolved", "dismissed").contains(decision)) throw ApiException.badRequest("invalid decision");
        var result = reports.updateOne(and(eq("_id", id), eq("status", "open")),
                Updates.combine(Updates.set("status", decision), Updates.set("reviewedBy", reviewer.userId()),
                        Updates.set("reviewedAt", new Date())));
        if (result.getMatchedCount() == 0) throw missing();
    }
}
