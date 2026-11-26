package com.example.throttle.store.redis;

import com.example.throttle.model.AcquireResult;
import com.example.throttle.model.LimitResult;
import com.example.throttle.model.Mode;
import com.example.throttle.model.Outcome;
import com.example.throttle.model.Permit;
import com.example.throttle.model.RateParams;
import com.example.throttle.spi.LimitStore;
import io.lettuce.core.ScriptOutputType;
import io.lettuce.core.api.async.RedisAsyncCommands;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletionStage;

/**
 * {@link LimitStore} em Redis (Lettuce, API assíncrona). Cada operação é um script Lua, portanto atômica
 * e com um único round-trip. A semântica espelha a do {@code InMemoryLimitStore}.
 *
 * <ul>
 *   <li>RATE: token bucket com relógio do próprio Redis ({@code TIME}) e um segundo balde para o teto
 *       de segurança.</li>
 *   <li>QUOTA: contador por período, com TTL até o fim do período mais margem.</li>
 *   <li>CONCURRENCY: ZSET de leases (score = expiração). Instância que cai não vaza vaga: o lease expira.
 *       O lease deve ser maior que a duração máxima de uma requisição.</li>
 * </ul>
 *
 * <p>Requer Redis 6.0 ou superior ({@code SET ... KEEPTTL}). Em Redis Cluster cada script toca uma única chave.
 */
public final class RedisLimitStore implements LimitStore {

    private static final int ALLOWED = 0;
    private static final int SOFT_EXCEEDED = 1;
    private static final int BLOCKED = 2;
    private static final int CEILING_BLOCKED = 3;

    /** ARGV: pCap, pAmount, periodMs, soft, qCap, qAmount, ttlMs. Retorna {outcome, remaining, retryMs}. */
    private static final String RATE_SCRIPT = """
            local t = redis.call('TIME')
            local now = tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)
            local h = redis.call('HMGET', KEYS[1], 'p', 'q', 'ts')
            local pCap, pAmt, period = tonumber(ARGV[1]), tonumber(ARGV[2]), tonumber(ARGV[3])
            local soft = tonumber(ARGV[4]) == 1
            local qCap, qAmt = tonumber(ARGV[5]), tonumber(ARGV[6])
            local p, q, ts = tonumber(h[1]), tonumber(h[2]), tonumber(h[3])
            if p == nil or q == nil or ts == nil then p = pCap; q = qCap; ts = now end
            local elapsed = math.max(0, now - ts)
            p = math.min(pCap, p + elapsed * pAmt / period)
            q = math.min(qCap, q + elapsed * qAmt / period)
            local outcome
            local retry = 0
            if soft and q < 1 then
              outcome = 3
              retry = math.ceil((1 - q) * period / qAmt)
            elseif p >= 1 then
              p = p - 1
              if soft then q = q - 1 end
              outcome = 0
            elseif soft then
              q = q - 1
              outcome = 1
            else
              outcome = 2
              retry = math.ceil((1 - p) * period / pAmt)
            end
            redis.call('HSET', KEYS[1], 'p', p, 'q', q, 'ts', now)
            redis.call('PEXPIRE', KEYS[1], tonumber(ARGV[7]))
            return {outcome, math.floor(p), retry}
            """;

    /** ARGV: units, limit, ceiling, soft, ttlMs. Retorna {outcome, used, excess}. */
    private static final String QUOTA_SCRIPT = """
            local units, limit, ceiling = tonumber(ARGV[1]), tonumber(ARGV[2]), tonumber(ARGV[3])
            local soft = tonumber(ARGV[4]) == 1
            local used = tonumber(redis.call('GET', KEYS[1]) or '0')
            local newUsed = used + units
            if soft then
              if newUsed > ceiling then return {3, used, 0} end
            else
              if newUsed > limit then return {2, used, 0} end
            end
            redis.call('INCRBY', KEYS[1], units)
            if redis.call('PTTL', KEYS[1]) < 0 then redis.call('PEXPIRE', KEYS[1], tonumber(ARGV[5])) end
            local over = math.max(0, newUsed - limit) - math.max(0, used - limit)
            local outcome = 0
            if over > 0 then outcome = 1 end
            return {outcome, newUsed, over}
            """;

    /** ARGV: token, max, ceiling, soft, leaseMs. Retorna {outcome, active}. */
    private static final String ACQUIRE_SCRIPT = """
            local t = redis.call('TIME')
            local now = tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)
            redis.call('ZREMRANGEBYSCORE', KEYS[1], '-inf', now)
            local active = redis.call('ZCARD', KEYS[1])
            local max, ceiling = tonumber(ARGV[2]), tonumber(ARGV[3])
            local soft = tonumber(ARGV[4]) == 1
            local lease = tonumber(ARGV[5])
            local outcome = 0
            if soft then
              if active >= ceiling then return {3, active} end
              if active >= max then outcome = 1 end
            else
              if active >= max then return {2, active} end
            end
            redis.call('ZADD', KEYS[1], now + lease, ARGV[1])
            redis.call('PEXPIRE', KEYS[1], lease * 2)
            return {outcome, active + 1}
            """;

    /** ARGV: units. Nunca deixa a cota abaixo de zero e preserva o TTL. */
    private static final String COMPENSATE_SCRIPT = """
            local v = tonumber(redis.call('GET', KEYS[1]) or '0')
            if v > 0 then
              v = math.max(0, v - tonumber(ARGV[1]))
              redis.call('SET', KEYS[1], v, 'KEEPTTL')
            end
            return v
            """;

    private final RedisAsyncCommands<String, String> redis;

    public RedisLimitStore(RedisAsyncCommands<String, String> redis) {
        this.redis = redis;
    }

    @Override
    public CompletionStage<LimitResult> tryConsumeRate(String key, RateParams p, Mode mode) {
        return redis.<List<Object>>eval(RATE_SCRIPT, ScriptOutputType.MULTI, new String[]{key},
                        s(p.capacity()), s(p.amount()), s(p.periodMillis()), soft(mode),
                        s(p.ceilingCapacity()), s(p.ceilingAmount()), s(p.ttlMillis()))
                .thenApply(r -> new LimitResult(outcome(num(r, 0)), p.capacity(), num(r, 1), 0, 0, num(r, 2)));
    }

    @Override
    public CompletionStage<LimitResult> consumeQuota(String key, long limit, long ceiling, Mode mode,
                                                     long units, long ttlMillis) {
        return redis.<List<Object>>eval(QUOTA_SCRIPT, ScriptOutputType.MULTI, new String[]{key},
                        s(units), s(limit), s(ceiling), soft(mode), s(ttlMillis))
                .thenApply(r -> {
                    long used = num(r, 1);
                    return new LimitResult(outcome(num(r, 0)), limit, Math.max(0, limit - used), used, num(r, 2), 0);
                });
    }

    @Override
    public CompletionStage<AcquireResult> acquire(String key, long max, long ceiling, Mode mode, Duration lease) {
        String token = UUID.randomUUID().toString();
        return redis.<List<Object>>eval(ACQUIRE_SCRIPT, ScriptOutputType.MULTI, new String[]{key},
                        token, s(max), s(ceiling), soft(mode), s(lease.toMillis()))
                .thenApply(r -> {
                    Outcome outcome = outcome(num(r, 0));
                    long active = num(r, 1);
                    boolean granted = outcome == Outcome.ALLOWED || outcome == Outcome.SOFT_EXCEEDED;
                    return new AcquireResult(
                            new LimitResult(outcome, max, Math.max(0, max - active), active, 0, 0),
                            granted ? new Permit(key, token) : null);
                });
    }

    @Override
    public CompletionStage<Void> release(Permit permit) {
        return redis.zrem(permit.key(), permit.token()).thenAccept(removed -> { });
    }

    @Override
    public CompletionStage<Void> compensateQuota(String key, long units) {
        return redis.<Long>eval(COMPENSATE_SCRIPT, ScriptOutputType.INTEGER, new String[]{key}, s(units))
                .thenAccept(v -> { });
    }

    private static String s(long v) {
        return Long.toString(v);
    }

    private static String soft(Mode mode) {
        return mode == Mode.ALLOW_AND_METER ? "1" : "0";
    }

    private static long num(List<Object> r, int index) {
        return ((Number) r.get(index)).longValue();
    }

    private static Outcome outcome(long code) {
        return switch ((int) code) {
            case ALLOWED -> Outcome.ALLOWED;
            case SOFT_EXCEEDED -> Outcome.SOFT_EXCEEDED;
            case BLOCKED -> Outcome.BLOCKED;
            case CEILING_BLOCKED -> Outcome.CEILING_BLOCKED;
            default -> throw new IllegalStateException("Código de resultado desconhecido do script: " + code);
        };
    }
}
