package appeng.test.mockme;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.IChatComponent;
import net.minecraft.world.World;

import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import appeng.api.AEApi;
import appeng.api.config.Actionable;
import appeng.api.networking.crafting.ICraftingGrid;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.networking.storage.IStorageGrid;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AEKeyType;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.IStorageProvider;
import appeng.api.storage.MEStorage;
import appeng.api.storage.MountableStorage;
import appeng.api.storage.StorageChangeSink;
import appeng.api.storage.StorageMountOptions;
import appeng.api.storage.StorageMounts;
import appeng.api.storage.data.IAEItemStack;
import appeng.crafting.v2.CraftingJobV2;
import appeng.helpers.PatternHelper;
import appeng.me.cache.CraftingGridCache;
import appeng.me.cache.GridStorageCache;
import appeng.util.Platform;
import appeng.util.item.AEItemStack;

public class MockAESystem implements IStorageProvider {

    public final World world;
    public final MockGrid grid = new MockGrid();
    public final BaseActionSource dummyActionSource = new BaseActionSource();
    public final CraftingGridCache cgCache;
    public final GridStorageCache sgCache;
    private boolean dirtyPatterns = false;

    public MockAESystem(World world) {
        this.world = world;
        this.cgCache = grid.getCache(ICraftingGrid.class);
        this.sgCache = grid.getCache(IStorageGrid.class);
        sgCache.addGlobalStorageProvider(this);
    }

    public MockAESystem addStoredItem(ItemStack stack) {
        final IAEItemStack aeStack = AEItemStack.create(stack);
        this.itemStorage.add(aeStack);
        this.sgCache.invalidateCache();
        return this;
    }

    public CraftingJobV2 makeCraftingJob(ItemStack request) {
        if (dirtyPatterns) {
            dirtyPatterns = false;
            this.cgCache.setMockPatternsFromMethods();
        }
        return new CraftingJobV2(world, grid, dummyActionSource, AEItemStack.create(request), null);
    }

    public PatternBuilder newProcessingPattern() {
        dirtyPatterns = true;
        return new PatternBuilder(false);
    }

    public PatternBuilder newCraftingPattern() {
        dirtyPatterns = true;
        return new PatternBuilder(true);
    }

    public class PatternBuilder {

        public final boolean isCrafting;
        public final List<ItemStack> inputs = new ArrayList<>(9);
        public final List<ItemStack> outputs = new ArrayList<>(9);
        public boolean canUseSubstitutes = false;
        public boolean canBeSubstitute = false;
        public int priority = 0;

        private PatternBuilder(boolean isCrafting) {
            this.isCrafting = isCrafting;
        }

        public PatternBuilder allowUsingSubstitutes() {
            this.canUseSubstitutes = true;
            return this;
        }

        public PatternBuilder allowUsingSubstitutes(boolean allow) {
            this.canUseSubstitutes = allow;
            return this;
        }

        public PatternBuilder allowBeingASubstitute() {
            this.canBeSubstitute = true;
            return this;
        }

        public PatternBuilder allowBeingASubstitute(boolean allow) {
            this.canBeSubstitute = allow;
            return this;
        }

        public PatternBuilder addInput(ItemStack stack) {
            inputs.add(stack);
            return this;
        }

        public PatternBuilder addOutput(ItemStack stack) {
            outputs.add(stack);
            return this;
        }

        public PatternBuilder setPriority(int priority) {
            this.priority = priority;
            return this;
        }

        public void buildAndAdd() {
            final ItemStack encodedPattern = AEApi.instance().definitions().items().encodedPattern().maybeStack(1)
                    .get();
            final NBTTagCompound patternTags = new NBTTagCompound();
            patternTags.setBoolean("crafting", isCrafting);
            patternTags.setBoolean("substitute", canUseSubstitutes);
            patternTags.setBoolean("beSubstitute", canBeSubstitute);
            patternTags.setBoolean("crafting", isCrafting);
            final NBTTagList ins = new NBTTagList();
            final NBTTagList outs = new NBTTagList();
            for (ItemStack input : inputs) {
                NBTTagCompound nbt = new NBTTagCompound();
                if (input != null) {
                    Platform.writeItemStackToNBT(input, nbt);
                }
                ins.appendTag(nbt);
            }
            patternTags.setTag("in", ins);
            for (ItemStack output : outputs) {
                NBTTagCompound nbt = new NBTTagCompound();
                if (output != null) {
                    Platform.writeItemStackToNBT(output, nbt);
                }
                outs.appendTag(nbt);
            }
            patternTags.setTag("out", outs);
            encodedPattern.setTagCompound(patternTags);
            PatternHelper helper = new PatternHelper(encodedPattern, world);
            helper.setPriority(priority);
            cgCache.addCraftingOption(new MockCraftingMedium(), helper);
        }
    }

    // Simulated inventories
    private final InfiniteItemStorage itemStorage = new InfiniteItemStorage();

    @Override
    public void mountInventories(@NonNull StorageMounts storageMounts) {
        storageMounts.mount(this.itemStorage, StorageMountOptions.priority(0));
    }

    @NullMarked
    private static class InfiniteItemStorage implements MountableStorage {

        private final KeyCounter stored = new KeyCounter();
        private @Nullable StorageChangeSink changeSink;

        public void add(IAEItemStack input) {
            AEKey key = input.getKey();
            if (key != null && input.getStackSize() > 0) {
                this.stored.add(key, input.getStackSize());
            }
        }

        @Override
        public long insert(appeng.api.stacks.AEKey what, long amount,
                appeng.api.networking.security.BaseActionSource source) {
            return insertInternal(what, amount, appeng.api.config.Actionable.MODULATE, source);
        }

        @Override
        public long simulateInsert(appeng.api.stacks.AEKey what, long amount,
                appeng.api.networking.security.BaseActionSource source) {
            return insertInternal(what, amount, appeng.api.config.Actionable.SIMULATE, source);
        }

        private long insertInternal(AEKey what, long amount, Actionable mode, BaseActionSource source) {
            MEStorage.checkPreconditions(what, amount, mode, source);
            if (what.getType() != AEKeyType.items()) {
                return 0;
            }

            if (mode == Actionable.MODULATE) {
                this.stored.add(what, amount);
                recordExactDelta(what, amount);
            }
            return amount;
        }

        @Override
        public long extract(appeng.api.stacks.AEKey what, long amount,
                appeng.api.networking.security.BaseActionSource source) {
            return extractInternal(what, amount, appeng.api.config.Actionable.MODULATE, source);
        }

        @Override
        public long simulateExtract(appeng.api.stacks.AEKey what, long amount,
                appeng.api.networking.security.BaseActionSource source) {
            return extractInternal(what, amount, appeng.api.config.Actionable.SIMULATE, source);
        }

        private long extractInternal(AEKey what, long amount, Actionable mode, BaseActionSource source) {
            MEStorage.checkPreconditions(what, amount, mode, source);
            if (what.getType() != AEKeyType.items()) {
                return 0;
            }

            long storedAmount = this.stored.get(what);
            if (storedAmount <= 0) {
                return 0;
            }

            long extracted = Math.min(amount, storedAmount);
            if (mode == Actionable.MODULATE) {
                this.stored.remove(what, extracted);
                this.stored.removeZeros();
                recordExactDelta(what, -extracted);
            }
            return extracted;
        }

        @Override
        public long readAmount(AEKey key) {
            return this.stored.get(key);
        }

        @Override
        public void visitAmounts(appeng.api.storage.AmountVisitor out) {
            this.stored.removeZeros();
            for (var entry : this.stored) {
                if (!out.visit(entry.getKey(), entry.getLongValue())) return;
            }
        }

        @Override
        public void setChangeSink(@Nullable StorageChangeSink sink) {
            this.changeSink = sink;
        }

        @Override
        public IChatComponent getDescription() {
            return new ChatComponentText("Mock ME Storage");
        }

        private void recordExactDelta(AEKey key, long delta) {
            StorageChangeSink sink = this.changeSink;
            if (sink != null && delta != 0) {
                sink.recordExactDelta(key, delta);
            }
        }
    }
}
