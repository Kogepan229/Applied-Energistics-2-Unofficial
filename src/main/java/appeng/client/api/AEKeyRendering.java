package appeng.client.api;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import javax.annotation.Nullable;

import net.minecraft.client.Minecraft;
import net.minecraft.util.IIcon;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.World;

import appeng.api.stacks.AEKey;
import appeng.api.stacks.AEKeyType;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;

@SideOnly(Side.CLIENT)
public final class AEKeyRendering {

    private static volatile Map<AEKeyType, AEKeyRenderer<?>> renderers = new IdentityHashMap<>();

    private AEKeyRendering() {}

    public static synchronized <T extends AEKey> void register(AEKeyType type, Class<T> keyClass,
            AEKeyRenderer<T> renderer) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(keyClass, "keyClass");
        Objects.requireNonNull(renderer, "renderer");

        if (type.getKeyClass() != keyClass) {
            throw new IllegalArgumentException("Key class " + keyClass.getName() + " does not match type " + type);
        }

        Map<AEKeyType, AEKeyRenderer<?>> copy = new IdentityHashMap<>(renderers);
        if (copy.put(type, renderer) != null) {
            throw new IllegalArgumentException("Duplicate AE key renderer for type " + type);
        }
        renderers = copy;
    }

    @SuppressWarnings("unchecked")
    @Nullable
    private static <T extends AEKey> AEKeyRenderer<T> get(T key) {
        Objects.requireNonNull(key, "key");
        return (AEKeyRenderer<T>) renderers.get(key.getType());
    }

    @Nullable
    private static AEKeyRenderer<?> get(AEKeyType type) {
        Objects.requireNonNull(type, "type");
        return renderers.get(type);
    }

    private static <T extends AEKey> AEKeyRenderer<T> getOrThrow(T key) {
        AEKeyRenderer<T> renderer = get(key);
        if (renderer == null) {
            throw new IllegalArgumentException("Missing AE key renderer for type " + key.getType());
        }
        return renderer;
    }

    private static AEKeyRenderer<?> getOrThrow(AEKeyType type) {
        AEKeyRenderer<?> renderer = get(type);
        if (renderer == null) {
            throw new IllegalArgumentException("Missing AE key renderer for type " + type);
        }
        return renderer;
    }

    public static void drawInGui(Minecraft minecraft, int x, int y, AEKey key) {
        getOrThrow(key).drawInGui(minecraft, x, y, key);
    }

    public static void drawOnBlockFace(World world, AEKey key) {
        getOrThrow(key).drawOnBlockFace(world, key);
    }

    public static List<String> getTooltip(AEKey key) {
        return new ArrayList<>(getOrThrow(key).getTooltip(key));
    }

    public static ResourceLocation getButtonTexture(AEKeyType type) {
        return getOrThrow(type).getButtonTexture();
    }

    public static IIcon getButtonIcon(AEKeyType type) {
        return getOrThrow(type).getButtonIcon();
    }
}
