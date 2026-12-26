package com.example.flowoa.config;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.flowoa.domain.ApprovalApplication;
import com.example.flowoa.repository.ApprovalApplicationRepository;

/** 旧库没有提交时的档案，只能在升级时按当前可用资料补录一次。 */
@Component
public class ApplicantSnapshotMigration implements ApplicationRunner {
    private final ApprovalApplicationRepository applications;
    private final TransactionTemplate transactions;

    public ApplicantSnapshotMigration(ApprovalApplicationRepository applications, TransactionTemplate transactions) {
        this.applications = applications;
        this.transactions = transactions;
    }

    @Override
    public void run(ApplicationArguments args) {
        boolean more;
        do {
            more = Boolean.TRUE.equals(transactions.execute(status -> {
                var batch = applications.findTop100ByApplicantNameIsNullOrderByIdAsc();
                batch.forEach(ApprovalApplication::captureApplicant);
                return batch.size() == 100;
            }));
        } while (more);
    }
}
