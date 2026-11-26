package com.example.throttle.store.memory;

import com.example.throttle.model.AcquireResult;
import com.example.throttle.model.LimitResult;
import com.example.throttle.model.Mode;
import com.example.throttle.model.Outcome;
import com.example.throttle.model.Permit;
import com.example.throttle.model.RateParams;
import com.example.throttle.spi.LimitStore;

import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * {@link LimitStore} em memória, para testes e instância única. Os contadores não são compartilhados entre
 * instâncias: em produção com mais de uma réplica use o store Redis.
 *
 * <p>A semântica é idêntica à dos scripts Lua do store Redis (mesmos desfechos, mesmo teto de segurança).
 */
public final class InMemoryLimitStore implements LimitStore {

    private static final long PURGE_EVERY_OPS = 10_000;

    private final Clock clock;
    private final ConcurrentHashMap<String, RateState> rates = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, QuotaState> quotas = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, LeaseState> leases = new ConcurrentHashMap<>();
    private final AtomicLong ops = new AtomicLong();

    public InMemoryLimitStore() {
        this(Clock.systemUTC());
    }

    public InMemoryLimitStore(Clock clock) {
        this.clock = clock;
    }

    // ------------------------------------------------------------------ rate

    @Override
    public CompletionStage<LimitResult> tryConsumeRate(String key, RateParams p, Mode mode) {
        long now = clock.millis();
        maybePurge(now);
        RateState s = rates.computeIfAbsent(key, k -> new RateState(p, now));
        synchronized (s) {
            return done(s.consume(p, mode == Mode.ALLOW_AND_METER, now));
        }
    }

    private static final class RateState {
        double tokens;
        double ceilTokens;
        long ts;
        volatile long expiresAt;

        RateState(RateParams p, long now) {
            this.tokens = p.capacity();
            this.ceilTokens = p.ceilingCapacity();
            this.ts = now;
        }

        LimitResult consume(RateParams p, boolean soft, long now) {
            long elapsed = Math.max(0, now - ts);
            tokens = Math.min(p.capacity(), tokens + (double) elapsed * p.amount() / p.periodMillis());
            ceilTokens = Math.min(p.ceilingCapacity(), ceilTokens + (double) elapsed * p.ceilingAmount() / p.periodMillis());
            ts = now;
            expiresAt = now + p.ttlMillis();
            if (soft && ceilTokens < 1) {
                long retry = (long) Math.ceil((1 - ceilTokens) * p.periodMillis() / p.ceilingAmount());
                return new LimitResult(Outcome.CEILING_BLOCKED, p.capacity(), 0, 0, 0, retry);
            }
            if (tokens >= 1) {
                tokens -= 1;
                if (soft) {
                    ceilTokens -= 1;
                }
                return new LimitResult(Outcome.ALLOWED, p.capacity(), (long) Math.floor(tokens), 0, 0, 0);
            }
            if (soft) {
                ceilTokens -= 1;
                return new LimitResult(Outcome.SOFT_EXCEEDED, p.capacity(), 0, 0, 0, 0);
            }
            long retry = (long) Math.ceil((1 - tokens) * p.periodMillis() / p.amount());
            return new LimitResult(Outcome.BLOCKED, p.capacity(), 0, 0, 0, retry);
        }
    }

    // ------------------------------------------------------------------ cota

    @Override
    public CompletionStage<LimitResult> consumeQuota(String key, long limit, long ceiling, Mode mode,
                                                     long units, long ttlMillis) {
        long now = clock.millis();
        maybePurge(now);
        QuotaState s = quotas.compute(key, (k, old) ->
                old == null || old.expiresAt <= now ? new QuotaState(now + ttlMillis) : old);
        synchronized (s) {
            boolean soft = mode == Mode.ALLOW_AND_METER;
            long used = s.used;
            long newUsed = used + units;
            if (soft ? newUsed > ceiling : newUsed > limit) {
                return done(new LimitResult(soft ? Outcome.CEILING_BLOCKED : Outcome.BLOCKED,
                        limit, Math.max(0, limit - used), used, 0, 0));
            }
            s.used = newUsed;
            long excess = Math.max(0, newUsed - limit) - Math.max(0, used - limit);
            return done(new LimitResult(excess > 0 ? Outcome.SOFT_EXCEEDED : Outcome.ALLOWED,
                    limit, Math.max(0, limit - newUsed), newUsed, excess, 0));
        }
    }

    @Override
    public CompletionStage<Void> compensateQuota(String key, long units) {
        QuotaState s = quotas.get(key);
        if (s != null) {
            synchronized (s) {
                s.used = Math.max(0, s.used - units);
            }
        }
        return done(null);
    }

    private static final class QuotaState {
        long used;
        final long expiresAt;

        QuotaState(long expiresAt) {
            this.expiresAt = expiresAt;
        }
    }

    // ------------------------------------------------------------------ concorrência

    @Override
    public CompletionStage<AcquireResult> acquire(String key, long max, long ceiling, Mode mode, Duration lease) {
        long now = clock.millis();
        maybePurge(now);
        LeaseState s = leases.computeIfAbsent(key, k -> new LeaseState());
        synchronized (s) {
            s.expire(now);
            long active = s.tokens.size();
            boolean soft = mode == Mode.ALLOW_AND_METER;
            Outcome outcome = Outcome.ALLOWED;
            if (soft) {
                if (active >= ceiling) {
                    return done(new AcquireResult(new LimitResult(Outcome.CEILING_BLOCKED, max, 0, active, 0, 0), null));
                }
                if (active >= max) {
                    outcome = Outcome.SOFT_EXCEEDED;
                }
            } else if (active >= max) {
                return done(new AcquireResult(new LimitResult(Outcome.BLOCKED, max, 0, active, 0, 0), null));
            }
            String token = UUID.randomUUID().toString();
            s.tokens.put(token, now + lease.toMillis());
            long used = active + 1;
            return done(new AcquireResult(
                    new LimitResult(outcome, max, Math.max(0, max - used), used, 0, 0), new Permit(key, token)));
        }
    }

    @Override
    public CompletionStage<Void> release(Permit permit) {
        LeaseState s = leases.get(permit.key());
        if (s != null) {
            synchronized (s) {
                s.tokens.remove(permit.token());
            }
        }
        return done(null);
    }

    private static final class LeaseState {
        final Map<String, Long> tokens = new HashMap<>();

        void expire(long now) {
            tokens.values().removeIf(expiry -> expiry <= now);
        }
    }

    // ------------------------------------------------------------------ limpeza

    private void maybePurge(long now) {
        if (ops.incrementAndGet() % PURGE_EVERY_OPS == 0) {
            purgeExpired(now);
        }
    }

    /** Remove estados vencidos. Chamado periodicamente de forma automática; público para testes. */
    public void purgeExpired(long now) {
        rates.entrySet().removeIf(e -> e.getValue().expiresAt <= now);
        quotas.entrySet().removeIf(e -> e.getValue().expiresAt <= now);
        leases.entrySet().removeIf(e -> {
            synchronized (e.getValue()) {
                e.getValue().expire(now);
                return e.getValue().tokens.isEmpty();
            }
        });
    }

    private static <T> CompletionStage<T> done(T value) {
        return CompletableFuture.completedFuture(value);
    }
}
