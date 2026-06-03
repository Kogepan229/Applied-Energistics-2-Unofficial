package appeng.api.stacks;

import org.jspecify.annotations.NullMarked;

@NullMarked
public class GenericStack {

    final AEKey key;
    long amount;

    public GenericStack(AEKey key, long amount) {
        this.key = key;
        this.amount = amount;
    }

    public AEKey getKey() {
        return key;
    }

    public long getAmount() {
        return amount;
    }

    public void setAmount(long amount) {
        this.amount = amount;
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (!(obj instanceof GenericStack other)) {
            return false;
        }
        return this.amount == other.amount && this.key.equals(other.key);
    }

    @Override
    public int hashCode() {
        int result = this.key.hashCode();
        result = 31 * result + Long.hashCode(this.amount);
        return result;
    }
}
