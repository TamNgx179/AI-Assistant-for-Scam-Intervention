package com.scamintervention.platform.features.review;

import java.time.Instant;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import com.scamintervention.platform.common.web.ApiException;
import com.scamintervention.platform.features.auth.AccountDirectory;
import com.scamintervention.platform.features.review.dto.ReviewResponses.*;
import com.scamintervention.platform.features.review.schema.ReviewReadRepository;
import com.scamintervention.platform.features.review.schema.ReviewReadRepository.Row;
import com.scamintervention.platform.features.transfer.TransferReviewDetails;
import com.scamintervention.platform.features.transfer.ManualTransferReview;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

/** Staff read orchestration. One bounded consistent snapshot per response, without mutation locks. */
@Service
@Profile("api")
public class ReviewQueryService {
    private static final Logger log = LoggerFactory.getLogger(ReviewQueryService.class);
    private final ReviewReadRepository rows;
    private final AccountDirectory accounts;
    private final TransferReviewDetails details;
    private final ManualTransferReview reviews;
    private final TransactionTemplate read;

    public ReviewQueryService(ReviewReadRepository rows, AccountDirectory accounts, TransferReviewDetails details,
            TransactionTemplate transaction, ManualTransferReview reviews) {
        this.rows=rows; this.accounts=accounts; this.details=details;
        this.reviews=reviews;
        this.read=new TransactionTemplate(transaction.getTransactionManager());
        this.read.setReadOnly(true);
        this.read.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        this.read.setTimeout(3);
    }

    public Page list(ReviewFilter filter, String cursor, String rawLimit) {
        int limit = limit(rawLimit);
        ReviewCursor before = ReviewCursor.parse(cursor, filter, limit);
        return safeRead(() -> {
            List<Row> found=rows.list(filter, before, limit+1);
            boolean more=found.size()>limit;
            List<Row> page=more ? found.subList(0,limit) : found;
            Map<UUID,AccountDirectory.Account> actors=actors(page);
            List<Summary> items=page.stream().map(row -> summary(row,actors)).toList();
            String next=more ? new ReviewCursor(page.getLast().created(),page.getLast().id()).encode(filter,limit) : null;
            return new Page(items,rows.count(filter),next,rows.asOf(),Instant.now());
        });
    }

    public Stats stats(ReviewFilter filter) {
        return safeRead(() -> {
            var byStatus=new LinkedHashMap<String,Long>();
            var byRisk=new LinkedHashMap<String,Long>();
            List.of("HELD","RELEASED","CANCELLED","EXPIRED").forEach(key -> byStatus.put(key,0L));
            List.of("LOW","MEDIUM","HIGH","UNKNOWN").forEach(key -> byRisk.put(key,0L));
            long total=0;
            for(var bucket:rows.buckets(filter)) {
                byStatus.merge(bucket.status(),bucket.count(),Long::sum);
                byRisk.merge(bucket.risk()==null ? "UNKNOWN" : bucket.risk(),bucket.count(),Long::sum);
                total+=bucket.count();
            }
            return new Stats(total,byStatus,byRisk,rows.asOf(),Instant.now());
        });
    }

    public Detail detail(String rawId) {
        UUID id;
        try {
            id=UUID.fromString(rawId);
            if (!id.toString().equalsIgnoreCase(rawId)) throw new IllegalArgumentException();
        } catch (IllegalArgumentException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST,"REVIEW_FILTER_INVALID","The transfer ID is not valid.")
                    .withProperty("field","id");
        }
        return safeRead(() -> {
            Row projected=rows.find(id);
            if (projected==null) throw new ApiException(HttpStatus.NOT_FOUND,"REVIEW_TRANSFER_NOT_FOUND",
                    "The transfer is not available in review data.");
            var source=details.get(id);
            if (source==null) throw unavailable();
            var state=source.intervention();
            boolean ahead=source.current().version()>projected.version()
                    || !Objects.equals(source.current().status(),projected.status())
                    || (state!=null && (!Objects.equals(state.status(),projected.interventionStatus())
                        || !Objects.equals(state.mode(),projected.interventionMode())
                        || !Objects.equals(state.recommendation(),projected.recommendation())
                        || !Objects.equals(state.closeReason(),projected.closeReason())
                        || !Objects.equals(state.closedAt(),projected.closedAt())));
            return new Detail(summary(projected,actors(List.of(projected))),source.current(),state,
                    source.transcript(),ahead,rows.asOf(),Instant.now(),reviews.read(id));
        });
    }

    private <T> T safeRead(Supplier<T> action) {
        try {
            return read.execute(tx -> { rows.boundStatementTime(); return action.get(); });
        } catch (DataAccessException | TransactionException e) {
            log.warn("review_read_unavailable type={}",e.getClass().getSimpleName());
            throw unavailable();
        }
    }
    private Map<UUID,AccountDirectory.Account> actors(List<Row> page) {
        var ids=new HashSet<UUID>();
        for(var row:page) { if(row.sender()!=null) ids.add(row.sender()); if(row.recipient()!=null) ids.add(row.recipient()); }
        return ids.isEmpty() ? Map.of() : accounts.findAll(ids);
    }
    private static Summary summary(Row row, Map<UUID,AccountDirectory.Account> actors) {
        return new Summary(row.id(),row.version(),row.created(),row.amount(),row.status(),row.lane(),
                row.risk(),row.holdReason(),row.expires(),row.released(),party(row.sender(),actors),party(row.recipient(),actors),
                row.interventionStatus()==null ? null : new Intervention(row.interventionStatus(),row.interventionMode(),
                        row.recommendation(),row.closeReason(),row.closedAt()));
    }
    private static Participant party(UUID id,Map<UUID,AccountDirectory.Account> actors) {
        var account=id==null ? null : actors.get(id);
        return new Participant(account==null ? null : id,account==null ? null : account.username(),account==null);
    }
    private static int limit(String raw) {
        if (raw==null || raw.isBlank()) return 25;
        try { int n=Integer.parseInt(raw); if(n>=1 && n<=100) return n; }
        catch (NumberFormatException ignored) { }
        throw new ApiException(HttpStatus.BAD_REQUEST,"REVIEW_LIMIT_INVALID","limit must be between 1 and 100.")
                .withProperty("field","limit");
    }
    private static ApiException unavailable() {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE,"REVIEW_UNAVAILABLE","Review data is temporarily unavailable.");
    }
}
