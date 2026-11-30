package com.mealrelay.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.mealrelay.IntegrationTestBase;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * "Send the e-mail only if the change was saved". The other tests run inside a transaction that is rolled back, so this
 * one uses real transactions that commit or roll back.
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class TransactionHooksTests extends IntegrationTestBase {

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Test
    void theActionRunsAfterACommitAndNeverAfterARollback() {
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        AtomicInteger runs = new AtomicInteger();

        template.executeWithoutResult(status -> {
            TransactionHooks.afterCommit(true, runs::incrementAndGet);
            assertThat(runs).as("not before the commit").hasValue(0);
        });
        assertThat(runs).hasValue(1);

        template.executeWithoutResult(status -> {
            TransactionHooks.afterCommit(true, runs::incrementAndGet);
            status.setRollbackOnly();
        });
        assertThat(runs).as("a rolled-back change sends nothing").hasValue(1);

        try {
            template.executeWithoutResult(status -> {
                TransactionHooks.afterCommit(true, runs::incrementAndGet);
                throw new IllegalStateException("boom");
            });
        } catch (IllegalStateException expected) {
            // the transaction was rolled back
        }
        assertThat(runs).hasValue(1);
    }

    @Test
    void withoutATransactionOrWhenSwitchedOffTheActionRunsAtOnce() {
        AtomicInteger runs = new AtomicInteger();

        TransactionHooks.afterCommit(true, runs::incrementAndGet); // no transaction here
        assertThat(runs).hasValue(1);

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            TransactionHooks.afterCommit(false, runs::incrementAndGet);
            assertThat(runs).as("switched off: immediately").hasValue(2);
        });
    }
}
