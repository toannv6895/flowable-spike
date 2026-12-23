package com.example.spike.sla.application;

import com.example.spike.sla.infrastructure.persistence.SlaTimerEntity;
import com.example.spike.sla.infrastructure.persistence.SlaTimerRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Atomic timer claim shared by the poller and the Flowable job handler.
 * The claim is a single conditional UPDATE (PENDING → FIRED): exactly one
 * caller across threads/nodes wins, everyone else sees 0 updated rows and
 * must not fire. When called inside an existing transaction (Flowable job
 * execution) the claim joins it, so a handler failure rolls the claim back
 * and the job retry can fire the timer again.
 */
@Component
public class SlaTimerClaimService {

    private final SlaTimerRepository timerRepository;
    private final TransactionTemplate transactionTemplate;

    public SlaTimerClaimService(SlaTimerRepository timerRepository,
                                PlatformTransactionManager transactionManager) {
        this.timerRepository = timerRepository;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    public boolean claim(Long timerId) {
        Integer updated = transactionTemplate.execute(status -> timerRepository.claim(timerId,
                SlaTimerEntity.STATUS_PENDING, SlaTimerEntity.STATUS_FIRED));
        return updated != null && updated == 1;
    }
}
