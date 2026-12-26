package com.example.flowoa.config;

import java.util.regex.Pattern;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.flowoa.repository.NotificationRepository;

/** 只在升级旧数据时解析原始站内路径。旧通知无法可靠还原会签票号，保留为空。 */
@Component
public record NotificationSourceMigration(NotificationRepository repository, TransactionTemplate transactions)
        implements ApplicationRunner {
    private static final Pattern LEGACY = Pattern.compile("^/(applications|bulletins|tasks)/([1-9][0-9]{0,17})(?:[?#].*)?$");

    @Override
    public void run(ApplicationArguments args) {
        boolean more;
        do {
            more = Boolean.TRUE.equals(transactions.execute(status -> {
                var batch = repository.findFirst100BySourceTypeIsNullAndLinkIsNotNullOrderById();
                for (var n : batch) {
                    var match = LEGACY.matcher(n.getLink());
                    if (!match.matches()) {
                        n.source("OTHER", null, null);
                        continue;
                    }
                    String source = switch (match.group(1)) {
                        case "applications" -> "APPLICATION";
                        case "bulletins" -> "BULLETIN";
                        default -> "TASK";
                    };
                    n.source(source, Long.valueOf(match.group(2)), null);
                }
                return batch.size() == 100;
            }));
        } while (more);
    }
}
