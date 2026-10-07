package appeng.api.storage;

import java.util.Objects;
import java.util.function.Predicate;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import appeng.api.config.FuzzyMode;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AEKeyType;

/**
 * Selects stored candidates. Candidates are captured before the sink is invoked, so a query with a {@link #limit()}
 * captures only that many matches instead of the whole inventory.
 */
@NullMarked
public final class StorageCandidateQuery {

    private final @Nullable AEKey fuzzyKey;
    private final @Nullable FuzzyMode fuzzyMode;
    private final @Nullable AEKeyType type;
    private final Predicate<AEKey> filter;
    private final long minAmount;
    private final int limit;

    private StorageCandidateQuery(@Nullable AEKey fuzzyKey, @Nullable FuzzyMode fuzzyMode, @Nullable AEKeyType type,
            Predicate<AEKey> filter, long minAmount, int limit) {
        this.fuzzyKey = fuzzyKey;
        this.fuzzyMode = fuzzyMode;
        this.type = type;
        this.filter = filter;
        this.minAmount = minAmount;
        this.limit = limit;
    }

    private StorageCandidateQuery(@Nullable AEKey fuzzyKey, @Nullable FuzzyMode fuzzyMode, Predicate<AEKey> filter) {
        this(fuzzyKey, fuzzyMode, null, filter, 1, Integer.MAX_VALUE);
    }

    public static StorageCandidateQuery all() {
        return new StorageCandidateQuery(null, null, key -> true);
    }

    public static StorageCandidateQuery filter(Predicate<AEKey> filter) {
        return new StorageCandidateQuery(null, null, Objects.requireNonNull(filter, "filter"));
    }

    /** Candidates of one key type. Indexed sources visit only that type's entries. */
    public static StorageCandidateQuery ofType(AEKeyType type) {
        return new StorageCandidateQuery(
                null,
                null,
                Objects.requireNonNull(type, "type"),
                key -> true,
                1,
                Integer.MAX_VALUE);
    }

    public static StorageCandidateQuery fuzzy(AEKey key, FuzzyMode mode) {
        return new StorageCandidateQuery(
                Objects.requireNonNull(key, "key"),
                Objects.requireNonNull(mode, "mode"),
                candidate -> true);
    }

    public static StorageCandidateQuery fuzzy(AEKey key, FuzzyMode mode, Predicate<AEKey> filter) {
        return new StorageCandidateQuery(
                Objects.requireNonNull(key, "key"),
                Objects.requireNonNull(mode, "mode"),
                Objects.requireNonNull(filter, "filter"));
    }

    /** Skips candidates stored in a smaller amount. Amounts below 1 select every stored candidate. */
    public StorageCandidateQuery withMinAmount(long minAmount) {
        return new StorageCandidateQuery(fuzzyKey, fuzzyMode, type, filter, Math.max(1, minAmount), limit);
    }

    /**
     * Captures at most {@code limit} matching candidates. Which candidates are captured first is unspecified; a sink
     * that rejects some of them can repeat the query with a larger limit.
     */
    public StorageCandidateQuery withLimit(int limit) {
        if (limit <= 0) throw new IllegalArgumentException("limit must be positive: " + limit);
        return new StorageCandidateQuery(fuzzyKey, fuzzyMode, type, filter, minAmount, limit);
    }

    public @Nullable AEKey fuzzyKey() {
        return this.fuzzyKey;
    }

    public @Nullable FuzzyMode fuzzyMode() {
        return this.fuzzyMode;
    }

    public @Nullable AEKeyType type() {
        return this.type;
    }

    public long minAmount() {
        return this.minAmount;
    }

    public int limit() {
        return this.limit;
    }

    public boolean matches(AEKey key) {
        return (this.type == null || key.getType() == this.type) && this.filter.test(key);
    }

    /** Whether a candidate stored in {@code amount} is selected. */
    public boolean matches(AEKey key, long amount) {
        return amount >= this.minAmount && matches(key);
    }
}
