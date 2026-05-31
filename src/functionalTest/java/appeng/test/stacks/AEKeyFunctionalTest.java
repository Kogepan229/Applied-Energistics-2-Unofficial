package appeng.test.stacks;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;

import org.junit.jupiter.api.Test;

import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AEKeyTypeRegistry;
import appeng.api.storage.data.IAEStack;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;

public class AEKeyFunctionalTest {

    @Test
    public void testToStackPreservesZeroAmounts() {
        assertEquals(0, itemKey("zero-item").toStack(0).stackSize);
        assertEquals(0, fluidKey("zero-fluid").toStack(0).amount);
    }

    @Test
    public void testToStackClampsToVanillaStackLimits() {
        long amount = Integer.MAX_VALUE + 1L;

        assertEquals(Integer.MAX_VALUE, itemKey("large-item").toStack(amount).stackSize);
        assertEquals(Integer.MAX_VALUE, fluidKey("large-fluid").toStack(amount).amount);
    }

    @Test
    public void testToAEStackUsesRequestedAmount() {
        AEItemKey itemKey = itemKey("ae-stack-item");
        IAEStack<?> itemStack = itemKey.toAEStack(42);

        assertEquals(itemKey, itemStack.getKey());
        assertEquals(42, itemStack.getStackSize());

        AEFluidKey fluidKey = fluidKey("ae-stack-fluid");
        IAEStack<?> fluidStack = fluidKey.toAEStack(250);

        assertEquals(fluidKey, fluidStack.getKey());
        assertEquals(250, fluidStack.getStackSize());
    }

    @Test
    public void testToAEStackPreservesLongAmounts() {
        long amount = Integer.MAX_VALUE + 1L;

        AEItemKey itemKey = itemKey("large-ae-stack-item");
        IAEStack<?> itemStack = itemKey.toAEStack(amount);

        assertEquals(itemKey, itemStack.getKey());
        assertEquals(amount, itemStack.getStackSize());

        AEFluidKey fluidKey = fluidKey("large-ae-stack-fluid");
        IAEStack<?> fluidStack = fluidKey.toAEStack(amount);

        assertEquals(fluidKey, fluidStack.getKey());
        assertEquals(amount, fluidStack.getStackSize());
    }

    @Test
    public void testPacketRoundTrip() throws Exception {
        AEKeyTypeRegistry.finalizeRegistration();

        AEItemKey item = itemKey("packet-item");
        AEFluidKey fluid = fluidKey("packet-fluid");

        assertEquals(item, roundTripKey(item));
        assertEquals(fluid, roundTripKey(fluid));
        assertNull(roundTripKey(null));
    }

    private static AEItemKey itemKey(String tagValue) {
        ItemStack stack = new ItemStack(Items.diamond);
        NBTTagCompound tag = new NBTTagCompound();
        tag.setString("ae-key-test", tagValue);
        stack.setTagCompound(tag);
        return AEItemKey.of(stack);
    }

    private static AEFluidKey fluidKey(String tagValue) {
        FluidStack stack = new FluidStack(FluidRegistry.WATER, 1000);
        NBTTagCompound tag = new NBTTagCompound();
        tag.setString("ae-key-test", tagValue);
        stack.tag = tag;
        return AEFluidKey.of(stack);
    }

    private static AEKey roundTripKey(AEKey key) throws Exception {
        ByteBuf buffer = Unpooled.buffer();
        AEKey.writeKey(buffer, key);
        return AEKey.readKey(buffer);
    }
}
