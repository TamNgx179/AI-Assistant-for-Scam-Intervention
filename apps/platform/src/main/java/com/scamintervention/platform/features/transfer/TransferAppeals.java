package com.scamintervention.platform.features.transfer;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import com.scamintervention.platform.common.web.ApiException;
import com.scamintervention.platform.features.transfer.schema.AppealRepository;
import com.scamintervention.platform.features.transfer.schema.TransferRepository;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** Public transfer port. Decisions never execute a release or overwrite AI recommendations. */
@Service
@Profile("api")
public class TransferAppeals {
    public record Appeal(UUID id,UUID transferId,UUID requesterId,String reason,Instant requestedAt,
            String status,UUID actorId,String action,String decisionReason,Instant decidedAt,
            Long transferVersion,String beforeStatus,String afterStatus,Instant approvalExpiresAt,
            String currentStatus,Instant holdExpiresAt) {
        @Override public String toString() { return "TransferAppeal[id="+id+"]"; }
    }
    /** Customer response deliberately omits staff identity. Decision reason is customer-facing. */
    public record Customer(UUID id,String status,String reason,Instant requestedAt,String action,
            String decisionReason,Instant decidedAt,Instant approvalExpiresAt,String currentStatus,Instant holdExpiresAt) {
        @Override public String toString() { return "CustomerAppeal[redacted]"; }
    }
    private final TransferRepository transfers;
    private final AppealRepository appeals;
    private final InterventionService interventions;
    private final TransferEvents events;
    private final TransactionTemplate transaction;
    public TransferAppeals(TransferRepository transfers,AppealRepository appeals,InterventionService interventions,
            TransferEvents events,TransactionTemplate transaction) {
        this.transfers=transfers;this.appeals=appeals;this.interventions=interventions;this.events=events;
        this.transaction=new TransactionTemplate(transaction.getTransactionManager());
        this.transaction.setTimeout(3);
    }
    @Transactional(readOnly=true)
    public Appeal read(UUID id) { return appeals.get(id); }
    @Transactional(readOnly=true,timeout=3)
    public List<Appeal> inbox(String status,int limit) {
        if(!Set.of("PENDING","RESOLVED").contains(status) || limit<1 || limit>100) throw invalid();
        return appeals.list("PENDING".equals(status),limit);
    }
    @Transactional(readOnly=true)
    public Customer customer(UUID sender,UUID transfer) {
        interventions.owned(transfer,sender,false);
        return customer(appeals.get(transfer));
    }
    public Customer submit(UUID sender,UUID transfer,String rawReason) {
        String reason=reason(rawReason);
        return transaction.execute(tx -> {
            var row=interventions.owned(transfer,sender,true);
            var prior=appeals.get(transfer);
            if(prior!=null) {
                if(prior.reason().equals(reason)) return customer(prior);
                throw conflict("APPEAL_ALREADY_EXISTS");
            }
            if(row.getStatus()!=TransferTypes.Status.HELD) throw conflict("TRANSFER_STATE_CONFLICT");
            if(!Instant.now().isBefore(row.getExpiresAt())) throw conflict("HOLD_EXPIRED");
            appeals.request(UUID.randomUUID(),transfer,sender,reason,Instant.now());
            return customer(appeals.get(transfer));
        });
    }
    public Appeal decide(UUID actor,UUID transfer,UUID expectedAppealId,long expectedVersion,String action,String rawReason) {
        String reason=reason(rawReason);
        if(action==null || !Set.of("APPROVE","CANCEL","REJECT").contains(action) || expectedAppealId==null || expectedVersion<0) throw invalid();
        return transaction.execute(tx -> {
            var row=transfers.lockById(transfer).orElseThrow(TransferViews::notFound);
            var appeal=appeals.get(transfer);
            if(appeal==null || !appeal.id().equals(expectedAppealId)) throw conflict("APPEAL_NOT_FOUND");
            if(appeal.action()!=null) {
                if(action.equals(appeal.action()) && reason.equals(appeal.decisionReason())
                        && actor.equals(appeal.actorId()) && expectedVersion==appeal.transferVersion()) return appeal;
                throw conflict("APPEAL_ALREADY_RESOLVED");
            }
            if(expectedVersion!=row.getVersion()) throw conflict("VERSION_CONFLICT");
            Instant now=Instant.now();
            if(!"REJECT".equals(action)) {
                if(row.getStatus()!=TransferTypes.Status.HELD) throw conflict("TRANSFER_STATE_CONFLICT");
                if(!now.isBefore(row.getExpiresAt())) throw conflict("HOLD_EXPIRED");
            }
            String before=row.getStatus().name();
            Instant expires="APPROVE".equals(action)
                    ? (row.getExpiresAt().isBefore(now.plusSeconds(300))?row.getExpiresAt():now.plusSeconds(300)):null;
            if("CANCEL".equals(action)) {
                TransferStateMachine.check(row.getStatus(),TransferTypes.Status.CANCELLED);
                row.finish(TransferTypes.Status.CANCELLED,now);
                transfers.saveAndFlush(row);
                interventions.closeForFinalTransfer(transfer);
                events.decided(row,now,"ADMIN_REVIEW");
            }
            appeals.decide(transfer,actor,action,reason,expectedVersion,before,row.getStatus().name(),now,expires);
            return appeals.get(transfer);
        });
    }
    private static Customer customer(Appeal a) {
        return a==null?null:new Customer(a.id(),a.status(),a.reason(),a.requestedAt(),a.action(),a.decisionReason(),
                a.decidedAt(),a.approvalExpiresAt(),a.currentStatus(),a.holdExpiresAt());
    }
    private static String reason(String raw) {
        String value=raw==null?"":raw.strip();
        if(value.length()<10 || value.length()>500) throw invalid();
        return value;
    }
    private static ApiException invalid() {
        return new ApiException(HttpStatus.BAD_REQUEST,"APPEAL_INPUT_INVALID","The appeal request is not valid.");
    }
    private static ApiException conflict(String code) {
        return new ApiException(HttpStatus.CONFLICT,code,"The appeal or transfer state has changed.");
    }
}
