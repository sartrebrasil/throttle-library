package com.example.throttle.admin.shared;

import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Objects;

/**
 * Invalida os caches locais de planos e catálogo apenas depois do commit da transação,
 * evitando que leitores concorrentes recarreguem estado ainda não commitado.
 */
public final class CacheInvalidator {

    private final Runnable invalidateAction;

    public CacheInvalidator(Runnable invalidateAction) {
        this.invalidateAction = Objects.requireNonNull(invalidateAction, "invalidateAction");
    }

    public void invalidateAfterCommit() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    invalidateAction.run();
                }
            });
            return;
        }
        invalidateAction.run();
    }
}
