package com.mealrelay.service;

import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Small helper for "do this only if the current database transaction commits". */
final class TransactionHooks {

    private TransactionHooks() {
    }

    /**
     * Runs the action after the current transaction commits, never if it rolls back. Outside a transaction (or when
     * {@code onlyAfterCommit} is false) it runs at once.
     */
    static void afterCommit(boolean onlyAfterCommit, Runnable action) {
        if (onlyAfterCommit && TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }
}
