package appeng.api.stacks;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import javax.annotation.Nullable;

import org.jetbrains.annotations.ApiStatus;

import it.unimi.dsi.fastutil.bytes.Byte2ReferenceMap;
import it.unimi.dsi.fastutil.bytes.Byte2ReferenceOpenHashMap;
import it.unimi.dsi.fastutil.objects.Reference2ByteMap;
import it.unimi.dsi.fastutil.objects.Reference2ByteOpenHashMap;

public final class AEKeyTypeRegistry {

    public static final byte NULL_NETWORK_ID = 0;
    private static final int MINIMUM_NETWORK_ID = 1;

    private static final Map<String, AEKeyType> registry = new LinkedHashMap<>();
    private static final Reference2ByteMap<AEKeyType> typeToNetworkIdMap = new Reference2ByteOpenHashMap<>();
    private static final Byte2ReferenceMap<AEKeyType> networkIdToTypeMap = new Byte2ReferenceOpenHashMap<>();

    static {
        register(AEKeyType.items());
        register(AEKeyType.fluids());
    }

    private AEKeyTypeRegistry() {}

    public static synchronized void register(AEKeyType type) {
        Objects.requireNonNull(type, "type");
        if (registry.containsKey(type.getId())) {
            throw new IllegalArgumentException("Duplicate AE key type id: " + type.getId());
        }
        registry.put(type.getId(), type);
    }

    @ApiStatus.Internal
    public static synchronized void finalizeRegistration() {
        typeToNetworkIdMap.clear();
        networkIdToTypeMap.clear();
        sortRegistry();

        byte id = MINIMUM_NETWORK_ID;
        for (AEKeyType type : registry.values()) {
            typeToNetworkIdMap.put(type, id);
            networkIdToTypeMap.put(id, type);
            id++;
        }
    }

    @Nullable
    public static AEKeyType get(String id) {
        return registry.get(id);
    }

    @Nullable
    public static AEKeyType getByNetworkId(byte id) {
        return networkIdToTypeMap.get(id);
    }

    public static byte getNetworkId(AEKeyType type) {
        byte id = typeToNetworkIdMap.getByte(type);
        if (id < MINIMUM_NETWORK_ID) {
            throw new IllegalStateException(
                    "Cannot get network id for key type " + type.getId()
                            + " because it is not registered or not initialized yet.");
        }
        return id;
    }

    public static Collection<AEKeyType> getAllTypes() {
        return Collections.unmodifiableCollection(registry.values());
    }

    private static void sortRegistry() {
        ArrayList<AEKeyType> result = new ArrayList<>();
        ArrayList<AEKeyType> others = new ArrayList<>();

        for (AEKeyType type : registry.values()) {
            if (type == AEKeyType.items() || type == AEKeyType.fluids()) {
                continue;
            }
            others.add(type);
        }

        others.sort(Comparator.comparing(AEKeyType::getId));

        result.add(AEKeyType.items());
        result.add(AEKeyType.fluids());
        result.addAll(others);

        registry.clear();
        for (AEKeyType type : result) {
            registry.put(type.getId(), type);
        }
    }
}
