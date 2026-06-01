package appeng.me.storage;

import net.minecraft.event.ClickEvent;
import net.minecraft.event.HoverEvent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.ChatStyle;
import net.minecraft.util.EnumChatFormatting;
import net.minecraft.util.IChatComponent;
import net.minecraftforge.common.util.ForgeDirection;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.FluidTankInfo;
import net.minecraftforge.fluids.IFluidHandler;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import appeng.api.AEApi;
import appeng.api.config.Actionable;
import appeng.api.config.StorageFilter;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.networking.ticking.TickRateModulation;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.MEStorage;
import appeng.api.storage.data.IAEFluidStack;
import appeng.api.storage.data.IItemList;
import appeng.core.AELog;
import appeng.util.item.AEFluidStack;

@NullMarked
public final class ExternalFluidStorage implements MEStorage, TickingMEStorage, ExternalStorageChangeNotifier {

    private static boolean wrongFluidRemovedWarnIssued;

    private final IFluidHandler handler;
    private final ForgeDirection side;
    private IItemList<IAEFluidStack> cache = AEApi.instance().storage().createFluidList();
    private StorageFilter mode = StorageFilter.EXTRACTABLE_ONLY;
    private @Nullable Runnable changeListener;
    private boolean initialized;
    private boolean cacheDirty;

    public ExternalFluidStorage(IFluidHandler handler, ForgeDirection side) {
        this.handler = handler;
        this.side = side;
    }

    public void setMode(StorageFilter mode) {
        this.mode = mode;
    }

    @Override
    public void setChangeListener(@Nullable Runnable listener) {
        this.changeListener = listener;
    }

    @Override
    public long insert(AEKey what, long amount, Actionable mode, BaseActionSource source) {
        MEStorage.checkPreconditions(what, amount, mode, source);
        if (!(what instanceof AEFluidKey fluidKey) || !this.handler.canFill(this.side, fluidKey.getFluid())) {
            return 0;
        }

        int filled = this.handler.fill(this.side, fluidKey.toStack(amount), mode == Actionable.MODULATE);
        if (filled > 0 && mode == Actionable.MODULATE) {
            markCacheDirty();
        }
        return filled;
    }

    @Override
    public long extract(AEKey what, long amount, Actionable mode, BaseActionSource source) {
        MEStorage.checkPreconditions(what, amount, mode, source);
        if (!(what instanceof AEFluidKey fluidKey) || !this.handler.canDrain(this.side, fluidKey.getFluid())) {
            return 0;
        }

        FluidStack request = fluidKey.toStack(amount);
        FluidStack removed = this.handler.drain(this.side, request, mode == Actionable.MODULATE);
        if (removed == null || removed.amount == 0) {
            return 0;
        }

        if (!wrongFluidRemovedWarnIssued && !removed.isFluidEqual(request)) {
            wrongFluidRemovedWarnIssued = true;
            String issuesUrl = "https://github.com/GTNewHorizons/GT-New-Horizons-Modpack/issues/new";
            String msg = String.format(
                    "[AE2FC] ExternalFluidStorage.extract got the wrong fluids while extracting from %s. expected %s got %s. Please report this message if seen: ",
                    this.handler.getClass().getSimpleName(),
                    request.getUnlocalizedName(),
                    removed.getUnlocalizedName());
            AELog.warn(msg + issuesUrl);

            ChatComponentText chatTxt = new ChatComponentText(msg);
            chatTxt.setChatStyle(new ChatStyle().setColor(EnumChatFormatting.RED).setBold(true));

            ChatComponentText chatUrl = new ChatComponentText(issuesUrl);
            chatUrl.setChatStyle(
                    new ChatStyle().setUnderlined(true)
                            .setChatClickEvent(new ClickEvent(ClickEvent.Action.OPEN_URL, issuesUrl)).setChatHoverEvent(
                                    new HoverEvent(
                                            HoverEvent.Action.SHOW_TEXT,
                                            new ChatComponentText("Click to open link"))));

            ChatComponentText chat = new ChatComponentText("");
            chat.appendSibling(chatTxt);
            chat.appendSibling(chatUrl);

            MinecraftServer.getServer().getConfigurationManager().sendChatMsg(chat);
        }

        if (mode == Actionable.MODULATE) {
            markCacheDirty();
        }
        return removed.amount;
    }

    @Override
    public void getAvailableStacks(KeyCounter out) {
        if (!this.initialized || this.cacheDirty) {
            this.onTick();
        }
        for (IAEFluidStack stack : this.cache) {
            out.add(stack.getKey(), stack.getStackSize());
        }
    }

    @Override
    public IChatComponent getDescription() {
        return new ChatComponentText("External Fluid Storage");
    }

    @Override
    public TickRateModulation onTick() {
        FluidTankInfo[] tankProperties = this.handler.getTankInfo(this.side);
        IItemList<IAEFluidStack> current = AEApi.instance().storage().createFluidList();

        if (tankProperties != null) {
            for (FluidTankInfo tank : tankProperties) {
                if (tank.fluid != null && this.canExtractTankFluid(tank.fluid)) {
                    current.add(AEFluidStack.create(tank.fluid));
                }
            }
        }

        IItemList<IAEFluidStack> changes = AEApi.instance().storage().createFluidList();
        for (IAEFluidStack oldStack : this.cache) {
            changes.add(oldStack.copy().setStackSize(-oldStack.getStackSize()));
        }
        for (IAEFluidStack newStack : current) {
            changes.add(newStack);
        }

        this.cache = current;
        this.initialized = true;
        this.cacheDirty = false;
        boolean changed = false;
        for (IAEFluidStack stack : changes) {
            if (stack.getStackSize() != 0) {
                changed = true;
                break;
            }
        }

        return changed ? TickRateModulation.URGENT : TickRateModulation.SLOWER;
    }

    private void markCacheDirty() {
        this.cacheDirty = true;
        Runnable listener = this.changeListener;
        if (listener != null) {
            listener.run();
        }
    }

    private boolean canExtractTankFluid(FluidStack fluid) {
        if (this.mode != StorageFilter.EXTRACTABLE_ONLY) {
            return true;
        }

        if (!this.handler.canDrain(this.side, fluid.getFluid())) {
            return false;
        }

        FluidStack request = fluid.copy();
        request.amount = 1;
        FluidStack extracted = this.handler.drain(this.side, request, false);
        return extracted != null && extracted.amount > 0 && extracted.isFluidEqual(request);
    }
}
