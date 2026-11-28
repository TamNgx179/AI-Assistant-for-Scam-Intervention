package com.scamintervention.platform.features.transfer;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import com.scamintervention.platform.common.web.ApiException;
import com.scamintervention.platform.features.transfer.schema.ManualReviewRepository;
import com.scamintervention.platform.features.transfer.schema.TransferRepository;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** Staff commands serialize on the same parent lock as sender release and expiry. */
@Service
@Profile("api")
public class ManualTransferReview {
    public record Decision(UUID id,UUID transferId,UUID actorId,String action,String reason,Instant decidedAt,
            long transferVersion,String beforeStatus,String afterStatus,Instant approvalExpiresAt,
            UUID previousDecisionId,String provenance) {
        @Override public String toString() { return "ReviewDecision[id="+id+"]"; }
    }
    public record State(Decision latest,List<Decision> history,boolean hasMore) { }
    private final TransferRepository transfers;
    private final ManualReviewRepository reviews;
    private final InterventionService interventions;
    private final TransferEvents events;
    private final TransactionTemplate transaction;
    public ManualTransferReview(TransferRepository transfers,ManualReviewRepository reviews,InterventionService interventions,
            TransferEvents events,TransactionTemplate transaction) {
        this.transfers=transfers;this.reviews=reviews;this.interventions=interventions;this.events=events;
        this.transaction=new TransactionTemplate(transaction.getTransactionManager());
        this.transaction.setTimeout(3);
    }
    @Transactional(readOnly=true,timeout=3)
    public State read(UUID id) {
        var history=reviews.history(id,21);
        return new State(history.isEmpty()?null:history.getFirst(),List.copyOf(history.subList(0,Math.min(20,history.size()))),history.size()>20);
    }
    public Decision decide(UUID actor,UUID transfer,UUID commandId,long expectedVersion,UUID expectedDecisionId,String action,String rawReason) {
        String reason=rawReason==null?"":rawReason.strip();
        if(commandId==null || actor==null || action==null || !Set.of("APPROVE","CANCEL").contains(action)
                || expectedVersion<0 || reason.length()<10 || reason.length()>500)
            throw new ApiException(HttpStatus.BAD_REQUEST,"REVIEW_INPUT_INVALID","The review command is not valid.");
        try {
            return transaction.execute(tx -> {
                var row=transfers.lockById(transfer).orElseThrow(TransferViews::notFound);
                var prior=reviews.command(commandId);
                if(prior!=null) {
                    if(prior.transferId().equals(transfer) && actor.equals(prior.actorId()) && prior.action().equals(action)
                            && prior.reason().equals(reason) && expectedVersion==prior.transferVersion()
                            && Objects.equals(expectedDecisionId,prior.previousDecisionId())) return prior;
                    throw conflict("REVIEW_COMMAND_CONFLICT");
                }
                var history=reviews.history(transfer,1);
                UUID latest=history.isEmpty()?null:history.getFirst().id();
                if(!Objects.equals(latest,expectedDecisionId)) throw conflict("REVIEW_DECISION_CONFLICT");
                if(expectedVersion!=row.getVersion()) throw conflict("VERSION_CONFLICT");
                if(row.getStatus()!=TransferTypes.Status.HELD) throw conflict("TRANSFER_STATE_CONFLICT");
                Instant now=Instant.now();
                if(!now.isBefore(row.getExpiresAt())) throw conflict("HOLD_EXPIRED");
                Instant expires="APPROVE".equals(action)
                        ? (row.getExpiresAt().isBefore(now.plusSeconds(300))?row.getExpiresAt():now.plusSeconds(300)):null;
                String before=row.getStatus().name();
                if("CANCEL".equals(action)) {
                    TransferStateMachine.check(row.getStatus(),TransferTypes.Status.CANCELLED);
                    row.finish(TransferTypes.Status.CANCELLED,now);
                    transfers.saveAndFlush(row);
                    interventions.closeForFinalTransfer(transfer);
                    events.decided(row,now,"ADMIN_REVIEW");
                }
                var decision=new Decision(commandId,transfer,actor,action,reason,now,expectedVersion,
                        before,row.getStatus().name(),expires,latest,"MANUAL");
                reviews.append(decision);
                return decision;
            });
        } catch(DuplicateKeyException error) {
            throw conflict("REVIEW_COMMAND_CONFLICT");
        }
    }
    private static ApiException conflict(String code) {
        return new ApiException(HttpStatus.CONFLICT,code,"The review or transfer state has changed.");
    }
}
