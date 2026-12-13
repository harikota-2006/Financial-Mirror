package org.financialmirror;

import org.springframework.core.task.TaskRejectedException;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.stereotype.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Component
class AccountDelivery {
    private static final Logger LOG = LoggerFactory.getLogger(AccountDelivery.class);
    private final Accounts accounts;
    private final ThreadPoolTaskExecutor accountMailExecutor;

    AccountDelivery(Accounts accounts, ThreadPoolTaskExecutor accountMailExecutor) {
        this.accounts = accounts;
        this.accountMailExecutor = accountMailExecutor;
    }

    void issue(String address, String purpose) {
        try {
            accountMailExecutor.execute(() -> {
                try { accounts.issue(address, purpose); }
                catch (RuntimeException e) { LOG.warn("Account mail operation failed ({})", e.getClass().getSimpleName()); }
            });
        } catch (TaskRejectedException e) {
            LOG.warn("Account mail queue is at capacity");
        }
    }
}

@Configuration
class AccountMailConfiguration {
    @Bean
    ThreadPoolTaskExecutor accountMailExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(2);
        executor.setQueueCapacity(32);
        executor.setThreadNamePrefix("account-mail-");
        return executor;
    }
}
