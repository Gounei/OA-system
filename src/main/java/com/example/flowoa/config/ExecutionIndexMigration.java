package com.example.flowoa.config;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.flowoa.repository.ApprovalApplicationRepository;
import com.example.flowoa.service.FulfillmentService;
import com.example.flowoa.service.ExecutionHandoverService;

/** 只为升级前的单据解析一次办理明细。已办结、缺少明细的单据均不进入待办。 */
@Component
public record ExecutionIndexMigration(ApprovalApplicationRepository applications, FulfillmentService fulfillment,
                                      TransactionTemplate transactions, ExecutionHandoverService handover) implements ApplicationRunner {
    @Override
    public void run(ApplicationArguments args) {
        boolean more;
        do {
            more = Boolean.TRUE.equals(transactions.execute(status -> {
                var batch = applications.unindexedExecutions(PageRequest.of(0, 100));
                if (batch.isEmpty()) return false;
                var state = fulfillment.summarize(batch);
                for (var app : batch) {
                    var progress = state.get(app.getId());
                    app.setExecutionOpen(!progress.complete() && !progress.unknown());
                }
                return batch.size() == 100;
            }));
        } while (more);
        long cursor = 0;
        do {
            long after = cursor;
            cursor = transactions.execute(status -> handover.reconcileSeals(after));
        } while (cursor != 0);
    }
}
