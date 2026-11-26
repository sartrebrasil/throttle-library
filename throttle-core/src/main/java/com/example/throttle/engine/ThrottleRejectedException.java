package com.example.throttle.engine;

/** Lançada pela API programática ({@link ThrottleService#guard}) quando a operação é rejeitada. */
public class ThrottleRejectedException extends RuntimeException {

    private final transient Rejection rejection;

    public ThrottleRejectedException(Rejection rejection) {
        super("Throttle rejeitou a operação: policy=" + rejection.policy() + " reason=" + rejection.reason());
        this.rejection = rejection;
    }

    public Rejection rejection() {
        return rejection;
    }
}
