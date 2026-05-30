package appeng.test.stacks;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;

import org.junit.jupiter.api.Test;

import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AEKeyType;
import appeng.api.stacks.AEKeyTypeRegistry;
import it.unimi.dsi.fastutil.objects.ObjectLongPair;

public class AEKeyTypeFunctionalTest {

    @Test
    public void testRegistryBuiltins() {
        AEKeyTypeRegistry.finalizeRegistration();

        assertSame(AEKeyType.items(), AEKeyTypeRegistry.get("item"));
        assertSame(AEKeyType.fluids(), AEKeyTypeRegistry.get("fluid"));
        assertEquals(1, AEKeyTypeRegistry.getNetworkId(AEKeyType.items()));
        assertEquals(2, AEKeyTypeRegistry.getNetworkId(AEKeyType.fluids()));
        assertSame(AEKeyType.items(), AEKeyTypeRegistry.getByNetworkId((byte) 1));
        assertSame(AEKeyType.fluids(), AEKeyTypeRegistry.getByNetworkId((byte) 2));

        assertEquals(1, AEKeyType.items().getAmountPerUnit());
        assertEquals(8, AEKeyType.items().getAmountPerByte());
        assertEquals(1, AEKeyType.items().getAmountPerOperation());
        assertNull(AEKeyType.items().getUnitSymbol());

        assertEquals(1000, AEKeyType.fluids().getAmountPerUnit());
        assertEquals(8000, AEKeyType.fluids().getAmountPerByte());
        assertEquals(1000, AEKeyType.fluids().getAmountPerOperation());
        assertEquals("mB", AEKeyType.fluids().getUnitSymbol());
    }

    @Test
    public void testFluidContainerFillDoesNotMutateInputAndRequiresSingleContainer() {
        AEFluidKey water = fluidKey();
        ItemStack bucket = new ItemStack(Items.bucket, 1);

        ObjectLongPair<ItemStack> filled = AEKeyType.fluids().fillContainer(bucket, water, 1000);

        assertEquals(1000, filled.rightLong());
        assertEquals(Items.water_bucket, filled.left().getItem());
        assertEquals(Items.bucket, bucket.getItem());
        assertEquals(1, bucket.stackSize);

        ItemStack stackedBuckets = new ItemStack(Items.bucket, 2);
        assertThrows(
                IllegalArgumentException.class,
                () -> AEKeyType.fluids().fillContainer(stackedBuckets, water, 1000));

        assertEquals(Items.bucket, stackedBuckets.getItem());
        assertEquals(2, stackedBuckets.stackSize);

        assertThrows(IllegalArgumentException.class, () -> AEKeyType.fluids().fillContainer(bucket, itemKey(), 1000));
    }

    @Test
    public void testFluidContainerReadDoesNotMutateInputAndRequiresSingleContainer() {
        ItemStack waterBucket = new ItemStack(Items.water_bucket, 1);

        ObjectLongPair<AEKey> contained = AEKeyType.fluids().getStackFromContainerItem(waterBucket);

        assertSame(AEKeyType.fluids(), contained.left().getType());
        assertEquals(1000, contained.rightLong());
        assertEquals(Items.water_bucket, waterBucket.getItem());
        assertEquals(1, waterBucket.stackSize);

        ItemStack stackedWaterBuckets = new ItemStack(Items.water_bucket, 2);
        assertThrows(
                IllegalArgumentException.class,
                () -> AEKeyType.fluids().getStackFromContainerItem(stackedWaterBuckets));

        assertEquals(Items.water_bucket, stackedWaterBuckets.getItem());
        assertEquals(2, stackedWaterBuckets.stackSize);

        ItemStack stackedBucket = new ItemStack(Items.bucket, 2);
        assertThrows(IllegalArgumentException.class, () -> AEKeyType.fluids().convertStackFromItem(stackedBucket));

        assertEquals(Items.bucket, stackedBucket.getItem());
        assertEquals(2, stackedBucket.stackSize);
    }

    @Test
    public void testFluidContainerDrainDoesNotMutateInputAndRequiresSingleContainer() {
        AEFluidKey water = fluidKey();
        ItemStack waterBucket = new ItemStack(Items.water_bucket, 1);

        ObjectLongPair<ItemStack> drained = AEKeyType.fluids().drainStackFromContainer(waterBucket, water, 1000);

        assertEquals(1000, drained.rightLong());
        assertEquals(Items.bucket, drained.left().getItem());
        assertEquals(Items.water_bucket, waterBucket.getItem());
        assertEquals(1, waterBucket.stackSize);

        ItemStack stackedWaterBuckets = new ItemStack(Items.water_bucket, 2);
        assertThrows(
                IllegalArgumentException.class,
                () -> AEKeyType.fluids().drainStackFromContainer(stackedWaterBuckets, water, 1000));

        assertEquals(Items.water_bucket, stackedWaterBuckets.getItem());
        assertEquals(2, stackedWaterBuckets.stackSize);

        assertThrows(
                IllegalArgumentException.class,
                () -> AEKeyType.fluids().drainStackFromContainer(waterBucket, itemKey(), 1000));
    }

    private static AEFluidKey fluidKey() {
        return AEFluidKey.of(new FluidStack(FluidRegistry.WATER, 1000));
    }

    private static AEItemKey itemKey() {
        return AEItemKey.of(new ItemStack(Items.diamond));
    }
}
