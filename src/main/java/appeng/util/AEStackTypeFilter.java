package appeng.util;

import java.util.ArrayList;
import java.util.List;

import org.jspecify.annotations.NullMarked;

import appeng.api.stacks.AEKeyType;
import appeng.api.stacks.AEKeyTypeFilter;
import appeng.api.storage.data.AEStackTypeRegistry;
import appeng.api.storage.data.IAEStackType;
import appeng.container.guisync.IGuiPacketWritable;
import io.netty.buffer.ByteBuf;
import it.unimi.dsi.fastutil.objects.Reference2BooleanMap;
import it.unimi.dsi.fastutil.objects.Reference2BooleanMaps;
import it.unimi.dsi.fastutil.objects.Reference2BooleanOpenHashMap;

/** Legacy GUI/stack adapter. Storage code uses AEKeyTypeFilter directly. */
@NullMarked
public class AEStackTypeFilter extends AEKeyTypeFilter implements IGuiPacketWritable {

    public AEStackTypeFilter() {}

    public AEStackTypeFilter(AEKeyTypeFilter other) {
        super(other);
    }

    public AEStackTypeFilter(ByteBuf buf) {
        super(buf);
    }

    public boolean isEnabled(IAEStackType<?> type) {
        return isEnabled(type.getKeyType());
    }

    public void setEnabled(IAEStackType<?> type, boolean enabled) {
        setEnabled(type.getKeyType(), enabled);
    }

    public boolean toggle(IAEStackType<?> type) {
        return toggle(type.getKeyType());
    }

    public void setOnlyEnabled(IAEStackType<?> type) {
        setOnlyEnabled(type.getKeyType());
    }

    public Reference2BooleanMap<IAEStackType<?>> getImmutableFilters() {
        Reference2BooleanMap<IAEStackType<?>> result = new Reference2BooleanOpenHashMap<>();
        for (IAEStackType<?> type : AEStackTypeRegistry.getAllTypes()) result.put(type, isEnabled(type));
        return Reference2BooleanMaps.unmodifiable(result);
    }

    public Iterable<IAEStackType<?>> getEnabledTypes() {
        List<IAEStackType<?>> result = new ArrayList<>();
        for (AEKeyType type : getEnabledKeyTypes()) {
            IAEStackType<?> legacy = AEStackTypeRegistry.getType(type.getId());
            if (legacy != null) result.add(legacy);
        }
        return result;
    }
}
