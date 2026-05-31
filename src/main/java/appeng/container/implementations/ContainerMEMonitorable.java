/*
 * This file is part of Applied Energistics 2. Copyright (c) 2013 - 2014, AlgorithmX2, All rights reserved. Applied
 * Energistics 2 is free software: you can redistribute it and/or modify it under the terms of the GNU Lesser General
 * Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any
 * later version. Applied Energistics 2 is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY;
 * without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU Lesser General
 * Public License for more details. You should have received a copy of the GNU Lesser General Public License along with
 * Applied Energistics 2. If not, see <http://www.gnu.org/licenses/lgpl>.
 */

package appeng.container.implementations;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

import javax.annotation.Nonnull;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.inventory.ICrafting;
import net.minecraft.inventory.Slot;
import net.minecraft.item.ItemStack;
import net.minecraftforge.common.util.ForgeDirection;

import org.jetbrains.annotations.Nullable;

import com.google.common.collect.ImmutableList;
import com.gtnewhorizon.gtnhlib.item.ItemStackNBT;

import appeng.api.AEApi;
import appeng.api.config.Actionable;
import appeng.api.config.CraftingAllow;
import appeng.api.config.PinsRows;
import appeng.api.config.PowerMultiplier;
import appeng.api.config.SecurityPermissions;
import appeng.api.config.Settings;
import appeng.api.config.SortDir;
import appeng.api.config.SortOrder;
import appeng.api.config.ViewItems;
import appeng.api.implementations.guiobjects.IPortableCell;
import appeng.api.implementations.tiles.IMEChest;
import appeng.api.implementations.tiles.IViewCellStorage;
import appeng.api.networking.IGrid;
import appeng.api.networking.IGridHost;
import appeng.api.networking.IGridNode;
import appeng.api.networking.crafting.ICraftingCPU;
import appeng.api.networking.crafting.ICraftingGrid;
import appeng.api.networking.energy.IEnergyGrid;
import appeng.api.networking.security.PlayerSource;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.ITerminalHost;
import appeng.api.storage.ITerminalPins;
import appeng.api.storage.ITerminalTypeFilterProvider;
import appeng.api.storage.MEStorage;
import appeng.api.storage.data.AEStackTypeRegistry;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.storage.data.IAEStack;
import appeng.api.storage.data.IAEStackType;
import appeng.api.storage.data.TerminalInventoryEntry;
import appeng.api.util.IConfigManager;
import appeng.api.util.IConfigurableObject;
import appeng.container.AEBaseContainer;
import appeng.container.guisync.GuiSync;
import appeng.container.slot.AppEngSlot;
import appeng.container.slot.SlotRestrictedInput;
import appeng.container.slot.SlotRestrictedInput.PlacableItemType;
import appeng.container.sync.ActionHandler;
import appeng.container.sync.StreamCodecs;
import appeng.container.sync.SyncRegistrar;
import appeng.core.AELog;
import appeng.core.sync.network.NetworkHandler;
import appeng.core.sync.packets.PacketMonitorableTypeFilter;
import appeng.core.sync.packets.PacketTerminalInventoryUpdate;
import appeng.core.sync.packets.PacketValueConfig;
import appeng.helpers.IPinsHandler;
import appeng.helpers.MonitorableAction;
import appeng.helpers.WirelessTerminalGuiObject;
import appeng.items.contents.PinsHandler;
import appeng.items.misc.ItemMEStackPacket;
import appeng.items.storage.ItemViewCell;
import appeng.me.helpers.ChannelPowerSrc;
import appeng.util.ConfigManager;
import appeng.util.IConfigManagerHost;
import appeng.util.InventoryAdaptor;
import appeng.util.Platform;
import appeng.util.inv.AdaptorPlayerHand;
import appeng.util.item.AEItemStack;
import it.unimi.dsi.fastutil.objects.Object2LongMap;
import it.unimi.dsi.fastutil.objects.ObjectLongPair;
import it.unimi.dsi.fastutil.objects.Reference2BooleanMap;
import it.unimi.dsi.fastutil.objects.Reference2BooleanMap.Entry;

public class ContainerMEMonitorable extends AEBaseContainer
        implements IConfigManagerHost, IConfigurableObject, IPinsHandler {

    private final SlotRestrictedInput[] cellView = new SlotRestrictedInput[5];

    private final IncrementalUpdateHelper updateHelper = new IncrementalUpdateHelper();
    private final MEStorage inventory;
    private KeyCounter previousAvailableStacks = new KeyCounter();
    private Set<AEKey> previousCraftables = Collections.emptySet();

    private final IConfigManager clientCM;
    private final ITerminalHost host;
    private Reference2BooleanMap<IAEStackType<?>> typeFilters;

    private PinsHandler pinsHandler = null;

    @GuiSync(99)
    public boolean canAccessViewCells = false;

    @GuiSync(98)
    public boolean hasPower = false;

    private IConfigManagerHost gui;
    private IConfigManager serverCM;
    private IGridNode networkNode;

    public final ActionHandler<Integer> toggleViewCellAction;

    public ContainerMEMonitorable(final InventoryPlayer ip, final ITerminalHost monitorable) {
        this(ip, monitorable, true);
    }

    protected ContainerMEMonitorable(final InventoryPlayer ip, final ITerminalHost monitorable,
            final boolean bindInventory) {
        super(ip, monitorable);

        this.host = monitorable;
        this.inventory = monitorable.getInventory();
        this.clientCM = new ConfigManager(this);

        this.clientCM.registerSetting(Settings.SORT_BY, SortOrder.NAME);
        this.clientCM.registerSetting(Settings.VIEW_MODE, ViewItems.ALL);
        this.clientCM.registerSetting(Settings.SORT_DIRECTION, SortDir.ASCENDING);

        if (Platform.isServer()) {
            if (monitorable instanceof ITerminalPins t) {
                this.pinsHandler = t.getPinsHandler(ip.player);
            }

            this.serverCM = monitorable.getConfigManager();

            if (monitorable instanceof IGridHost igh) {
                this.networkNode = igh.getGridNode(ForgeDirection.UNKNOWN);
            }

            if (monitorable instanceof IPortableCell pc) {
                this.setPowerSource(pc);
            } else if (monitorable instanceof IMEChest imc) {
                this.setPowerSource(imc);
            } else if (this.networkNode != null) {
                final IGrid g = this.networkNode.getGrid();
                if (g != null) {
                    this.setPowerSource(new ChannelPowerSrc(this.networkNode, g.getCache(IEnergyGrid.class)));
                }
            }

            if (monitorable instanceof ITerminalTypeFilterProvider provider) {
                this.typeFilters = provider.getTypeFilter(ip.player);
            }
        }

        this.canAccessViewCells = false;
        if (monitorable instanceof IViewCellStorage vcs) {
            for (int y = 0; y < 5; y++) {
                this.cellView[y] = new SlotRestrictedInput(
                        PlacableItemType.VIEW_CELL,
                        vcs.getViewCellStorage(),
                        y,
                        206,
                        y * 18 + 8,
                        this.getInventoryPlayer());
                this.cellView[y].setAllowEdit(this.canAccessViewCells);
                this.addSlotToContainer(this.cellView[y]);
            }
        }

        if (bindInventory) {
            this.bindPlayerInventory(ip, 0, 0);
        }

        final SyncRegistrar sync = this.syncRegistrar();
        this.toggleViewCellAction = sync.actionC2S("toggleViewCell", StreamCodecs.intValue())
                .onServerAction(this::toggleViewCell);
    }

    public IGridNode getNetworkNode() {
        return this.networkNode;
    }

    @Override
    public void detectAndSendChanges() {
        if (Platform.isServer()) {
            for (final Settings set : this.serverCM.getSettings()) {
                final Enum<?> sideLocal = this.serverCM.getSetting(set);
                final Enum<?> sideRemote = this.clientCM.getSetting(set);

                if (sideLocal != sideRemote) {
                    this.clientCM.putSetting(set, sideLocal);
                    for (final Object crafter : this.crafters) {
                        try {
                            NetworkHandler.instance.sendTo(
                                    new PacketValueConfig(set.name(), sideLocal.name()),
                                    (EntityPlayerMP) crafter);
                        } catch (final IOException e) {
                            AELog.debug(e);
                        }
                    }
                }
            }

            if (pinsHandler != null) {
                updatePins(false);
            }

            this.sendInventoryUpdates();

            this.updatePowerStatus();

            final boolean oldAccessible = this.canAccessViewCells;
            this.canAccessViewCells = this.host instanceof WirelessTerminalGuiObject
                    || this.hasAccess(SecurityPermissions.BUILD, false);
            if (this.canAccessViewCells != oldAccessible) {
                for (int y = 0; y < 5; y++) {
                    if (this.cellView[y] != null) {
                        this.cellView[y].setAllowEdit(this.canAccessViewCells);
                    }
                }
            }

            super.detectAndSendChanges();
        }
    }

    protected void updatePowerStatus() {
        try {
            if (this.networkNode != null) {
                this.setPowered(this.networkNode.isActive());
            } else if (this.getPowerSource() instanceof IEnergyGrid) {
                this.setPowered(((IEnergyGrid) this.getPowerSource()).isNetworkPowered());
            } else {
                this.setPowered(
                        this.getPowerSource().extractAEPower(1, Actionable.SIMULATE, PowerMultiplier.CONFIG) > 0.8);
            }
        } catch (final Throwable t) {
            // :P
        }
    }

    @Override
    public void onUpdate(final String field, final Object oldValue, final Object newValue) {
        if (field.equals("canAccessViewCells")) {
            for (int y = 0; y < 5; y++) {
                if (this.cellView[y] != null) {
                    this.cellView[y].setAllowEdit(this.canAccessViewCells);
                }
            }
        }

        super.onUpdate(field, oldValue, newValue);
    }

    @Override
    public void addCraftingToCrafters(final ICrafting c) {
        super.addCraftingToCrafters(c);
        if (Platform.isServer() && c instanceof EntityPlayerMP player) {
            if (this.host instanceof ITerminalTypeFilterProvider provider) {
                this.typeFilters = provider.getTypeFilter(player);
                try {
                    NetworkHandler.instance.sendTo(new PacketMonitorableTypeFilter(this.typeFilters), player);
                } catch (final IOException e) {
                    AELog.debug(e);
                }
            }

            this.sendFullInventory(player);
        }
    }

    private void sendInventoryUpdates() {
        try {
            KeyCounter availableStacks = new KeyCounter();
            this.inventory.getAvailableStacks(availableStacks);
            availableStacks.removeZeros();

            Set<AEKey> craftables = this.getCraftables();

            boolean fullUpdate = this.updateHelper.isFullUpdate();
            if (!fullUpdate) {
                this.queueCounterChanges(availableStacks, this.previousAvailableStacks);
                this.queueCounterChanges(this.previousAvailableStacks, availableStacks);
                this.queueSetChanges(craftables, this.previousCraftables);
                this.queueSetChanges(this.previousCraftables, craftables);
            }

            if (fullUpdate || this.updateHelper.hasChanges()) {
                List<TerminalInventoryEntry> entries = this
                        .createTerminalEntries(fullUpdate, availableStacks, craftables);
                if (!entries.isEmpty() || fullUpdate) {
                    this.sendTerminalEntriesToAll(fullUpdate, entries);
                }
                this.updateHelper.commitChanges();
            }

            this.previousAvailableStacks = availableStacks;
            this.previousCraftables = craftables;
        } catch (final Exception e) {
            AELog.debug(e);
            this.updateHelper.reset();
        }
    }

    private void sendFullInventory(final EntityPlayerMP player) {
        try {
            KeyCounter availableStacks = new KeyCounter();
            this.inventory.getAvailableStacks(availableStacks);
            availableStacks.removeZeros();

            Set<AEKey> craftables = this.getCraftables();
            List<TerminalInventoryEntry> entries = this.createTerminalEntries(true, availableStacks, craftables);
            this.sendTerminalEntries(player, true, entries);
        } catch (final Exception e) {
            AELog.debug(e);
        }
    }

    private void queueCounterChanges(KeyCounter left, KeyCounter right) {
        for (Object2LongMap.Entry<AEKey> entry : left) {
            AEKey key = entry.getKey();
            if (this.isKeyVisible(key) && entry.getLongValue() != right.get(key)) {
                this.updateHelper.addChange(key);
            }
        }
    }

    private void queueSetChanges(Set<AEKey> left, Set<AEKey> right) {
        for (AEKey key : left) {
            if (this.isKeyVisible(key) && !right.contains(key)) {
                this.updateHelper.addChange(key);
            }
        }
    }

    private List<TerminalInventoryEntry> createTerminalEntries(boolean fullUpdate, KeyCounter availableStacks,
            Set<AEKey> craftables) {
        List<TerminalInventoryEntry> entries = new ArrayList<>();

        if (fullUpdate) {
            for (Object2LongMap.Entry<AEKey> entry : availableStacks) {
                AEKey key = entry.getKey();
                if (this.isKeyVisible(key)) {
                    entries.add(this.createTerminalEntry(key, availableStacks, craftables, true));
                }
            }
            for (AEKey key : craftables) {
                if (this.isKeyVisible(key) && availableStacks.get(key) <= 0) {
                    entries.add(this.createTerminalEntry(key, availableStacks, craftables, true));
                }
            }
        } else {
            for (AEKey key : this.updateHelper) {
                if (this.isKeyVisible(key)) {
                    entries.add(this.createTerminalEntry(key, availableStacks, craftables, false));
                }
            }
        }

        return entries;
    }

    private TerminalInventoryEntry createTerminalEntry(AEKey key, KeyCounter availableStacks, Set<AEKey> craftables,
            boolean forceKey) {
        long storedAmount = availableStacks.get(key);
        boolean craftable = craftables.contains(key);
        Long existingSerial = this.updateHelper.getSerial(key);
        long serial = existingSerial == null ? this.updateHelper.getOrAssignSerial(key) : existingSerial;
        AEKey sentKey = forceKey || existingSerial == null ? key : null;
        if (storedAmount <= 0 && !craftable) {
            this.updateHelper.removeSerial(serial);
        }
        return new TerminalInventoryEntry(serial, sentKey, Math.max(0, storedAmount), craftable);
    }

    private void sendTerminalEntriesToAll(boolean fullUpdate, List<TerminalInventoryEntry> entries) {
        for (final Object c : this.crafters) {
            if (c instanceof EntityPlayerMP player) {
                this.sendTerminalEntries(player, fullUpdate, entries);
            }
        }
    }

    private void sendTerminalEntries(EntityPlayerMP player, boolean fullUpdate, List<TerminalInventoryEntry> entries) {
        final int maxEntriesPerPacket = 2048;
        for (int start = 0; start < entries.size() || start == 0; start += maxEntriesPerPacket) {
            int end = Math.min(start + maxEntriesPerPacket, entries.size());
            if (start >= end && !fullUpdate) {
                break;
            }
            try {
                NetworkHandler.instance.sendTo(
                        new PacketTerminalInventoryUpdate(
                                this.windowId,
                                fullUpdate && start == 0,
                                entries.subList(start, end)),
                        player);
            } catch (final IOException e) {
                AELog.debug(e);
            }
        }
    }

    private Set<AEKey> getCraftables() {
        IGrid grid = this.networkNode == null ? null : this.networkNode.getGrid();
        if (grid == null) {
            return Collections.emptySet();
        }

        ICraftingGrid craftingGrid = grid.getCache(ICraftingGrid.class);
        return craftingGrid.getCraftables(this::isKeyVisible);
    }

    private boolean isKeyVisible(AEKey key) {
        if (this.typeFilters == null) {
            return true;
        }

        IAEStack<?> stack = key.toAEStack();
        return this.typeFilters.getBoolean(stack.getStackType());
    }

    @Override
    public void removeCraftingFromCrafters(final ICrafting c) {
        super.removeCraftingFromCrafters(c);
    }

    @Override
    public void onContainerClosed(final EntityPlayer player) {
        super.onContainerClosed(player);
    }

    @Override
    @SuppressWarnings({ "rawtypes" })
    public void updateSetting(final IConfigManager manager, final Enum settingName, final Enum newValue) {
        if (this.getGui() != null) {
            this.getGui().updateSetting(manager, settingName, newValue);
        }
    }

    @Override
    public IConfigManager getConfigManager() {
        if (Platform.isServer()) {
            return this.serverCM;
        }
        return this.clientCM;
    }

    public ItemStack[] getViewCells() {
        final ItemStack[] list = new ItemStack[this.cellView.length];

        for (int x = 0; x < this.cellView.length; x++) {
            list[x] = this.cellView[x].getStack();
        }

        return list;
    }

    public SlotRestrictedInput getCellViewSlot(final int index) {
        return this.cellView[index];
    }

    public SlotRestrictedInput[] getCellViewSlots() {
        return this.cellView;
    }

    public void toggleViewCell(int slotIdx) {
        if (!this.canAccessViewCells) return;
        Slot slot = getSlot(slotIdx);
        if (!(slot instanceof SlotRestrictedInput)) return;
        ItemStack cellStack = slot.getStack();
        if (cellStack == null) return;
        if (!(cellStack.getItem() instanceof ItemViewCell viewCell)) return;
        viewCell.toggleViewMode(cellStack);
        detectAndSendChanges();
    }

    public void updateTypeFilters(Reference2BooleanMap<IAEStackType<?>> map) {
        if (this.host instanceof ITerminalTypeFilterProvider provider) {
            for (Entry<IAEStackType<?>> entry : map.reference2BooleanEntrySet()) {
                this.typeFilters.put(entry.getKey(), entry.getBooleanValue());
            }

            provider.saveTypeFilter();
            this.updateHelper.reset();
            this.previousAvailableStacks = new KeyCounter();
            this.previousCraftables = Collections.emptySet();
        }
    }

    public boolean isPowered() {
        return this.hasPower;
    }

    private void setPowered(final boolean isPowered) {
        this.hasPower = isPowered;
    }

    private IConfigManagerHost getGui() {
        return this.gui;
    }

    public void setGui(@Nonnull final IConfigManagerHost gui) {
        this.gui = gui;
    }

    public boolean isAPatternTerminal() {
        return false;
    }

    public MEStorage getStorageInventory() {
        return this.inventory;
    }

    private int lastUpdate = 20;

    public void updatePins(boolean forceUpdate) {
        if (pinsHandler == null || !(host instanceof ITerminalPins itp)) return;

        boolean hasCraftingPins = pinsHandler.getCraftingPinsRows() != PinsRows.DISABLED;
        ++lastUpdate;
        if (!forceUpdate && lastUpdate <= 20) return;
        lastUpdate = 0;
        if (hasCraftingPins) {
            final ICraftingGrid cc = itp.getGrid().getCache(ICraftingGrid.class);
            final ImmutableList<ICraftingCPU> cpuList = cc.getCpus().asList();

            List<IAEStack<?>> craftedItems = new ArrayList<>();

            // fetch the first available crafting output
            for (int i = 0; i < cpuList.size(); i++) {
                ICraftingCPU cpu = cpuList.get(i);
                IAEStack<?> output = cpu.getFinalMultiOutput();
                if (cpu.getCraftingAllowMode() != CraftingAllow.ONLY_NONPLAYER && output != null
                        && cpu.getCurrentJobSource() instanceof PlayerSource src
                        && src.player == pinsHandler.getPlayer()) {
                    if (craftedItems.contains(output)) {
                        continue; // skip if already added
                    }
                    if (cpu.isBusy()) craftedItems.add(0, output.copy());
                    else craftedItems.add(output.copy());
                }
            }

            pinsHandler.addItemsToPins(craftedItems);
        }
        pinsHandler.update(forceUpdate);
    }

    @Override
    public void setPin(AEKey key, int idx) {
        if (pinsHandler == null || !(host instanceof ITerminalPins itp)) return;

        if (key == null) {
            AEKey unpinnedKey = pinsHandler.getPin(idx);
            if (unpinnedKey != null) {
                final ICraftingGrid cc = itp.getGrid().getCache(ICraftingGrid.class);
                if (!resetFinalOutputForUnpinnedKey(cc.getCpus(), unpinnedKey)) {
                    return;
                }
            }
        }
        pinsHandler.setPin(idx, key);
        updatePins(true);
    }

    static boolean resetFinalOutputForUnpinnedKey(Iterable<? extends ICraftingCPU> cpus, AEKey unpinnedKey) {
        for (ICraftingCPU cpu : cpus) {
            IAEStack<?> output = cpu.getFinalMultiOutput();
            if (cpu.getCraftingAllowMode() == CraftingAllow.ONLY_NONPLAYER || output == null) {
                continue;
            }

            if (!unpinnedKey.equals(output.getKey())) {
                continue;
            }

            if (cpu.isBusy()) {
                return false;
            }

            cpu.resetFinalOutput();
        }

        return true;
    }

    @Override
    public AEKey getPin(int idx) {
        if (pinsHandler == null) return null;
        return pinsHandler.getPin(idx);
    }

    @Override
    public void setPinsRows(PinsRows craftingRows, PinsRows playerRows) {
        if (pinsHandler == null) return;
        pinsHandler.setPinsRows(craftingRows, playerRows);
        updatePins(true);
    }

    public PinsRows getCraftingPinsRows() {
        return pinsHandler != null ? pinsHandler.getCraftingPinsRows() : PinsRows.DISABLED;
    }

    public PinsRows getPlayerPinsRows() {
        return pinsHandler != null ? pinsHandler.getPlayerPinsRows() : PinsRows.DISABLED;
    }

    public PinsHandler getPinsHandler() {
        return pinsHandler;
    }

    @Nullable
    private AEKey getVisibleKey(IAEStack<?> stack) {
        AEKey key = stack.getKey();
        if (!this.isKeyVisible(key)) {
            return null;
        }
        return key;
    }

    @Nullable
    private IAEStack<?> getAvailableStack(IAEStack<?> stack) {
        AEKey key = this.getVisibleKey(stack);
        if (key == null) {
            return null;
        }

        KeyCounter available = new KeyCounter();
        this.host.getInventory().getAvailableStacks(available);
        long amount = available.get(key);
        return amount <= 0 ? null : key.toAEStack(amount);
    }

    private long insertStack(IAEStack<?> stack, Actionable mode) {
        AEKey key = this.getVisibleKey(stack);
        if (key == null) {
            return 0;
        }
        return this.host.getInventory().insert(key, stack.getStackSize(), mode, this.getActionSource());
    }

    private long extractStack(IAEStack<?> stack, Actionable mode) {
        AEKey key = this.getVisibleKey(stack);
        if (key == null) {
            return 0;
        }
        return this.host.getInventory().extract(key, stack.getStackSize(), mode, this.getActionSource());
    }

    @Nullable
    private IAEStack<?> insertStackReturningLeftover(IAEStack<?> stack, Actionable mode) {
        AEKey key = this.getVisibleKey(stack);
        if (key == null) {
            return stack;
        }
        long inserted = this.host.getInventory().insert(key, stack.getStackSize(), mode, this.getActionSource());
        return inserted >= stack.getStackSize() ? null : key.toAEStack(stack.getStackSize() - inserted);
    }

    @Nullable
    private IAEStack<?> extractStackReturning(IAEStack<?> stack, Actionable mode) {
        AEKey key = this.getVisibleKey(stack);
        if (key == null) {
            return null;
        }
        long extracted = this.host.getInventory().extract(key, stack.getStackSize(), mode, this.getActionSource());
        return extracted <= 0 ? null : key.toAEStack(extracted);
    }

    @Nullable
    private IAEStack<?> insertStackPowered(IAEStack<?> stack) {
        return this.insertStackPowered(stack, Actionable.MODULATE);
    }

    @Nullable
    private IAEStack<?> insertStackPowered(IAEStack<?> stack, Actionable mode) {
        if (this.getPowerSource() == null) {
            return stack;
        }
        AEKey key = this.getVisibleKey(stack);
        if (key == null) {
            return stack;
        }

        long inserted = Platform.poweredInsert(
                this.getPowerSource(),
                this.host.getInventory(),
                key,
                stack.getStackSize(),
                this.getActionSource(),
                mode);
        return inserted >= stack.getStackSize() ? null : key.toAEStack(stack.getStackSize() - inserted);
    }

    @Nullable
    private IAEStack<?> extractStackPowered(IAEStack<?> stack) {
        return this.extractStackPowered(stack, Actionable.MODULATE);
    }

    @Nullable
    private IAEStack<?> extractStackPowered(IAEStack<?> stack, Actionable mode) {
        if (this.getPowerSource() == null) {
            return null;
        }
        AEKey key = this.getVisibleKey(stack);
        if (key == null) {
            return null;
        }

        long extracted = Platform.poweredExtraction(
                this.getPowerSource(),
                this.host.getInventory(),
                key,
                stack.getStackSize(),
                this.getActionSource(),
                mode);
        return extracted <= 0 ? null : key.toAEStack(extracted);
    }

    @SuppressWarnings({ "unchecked", "rawtypes" })
    public void doMonitorableAction(MonitorableAction action, int custom, final EntityPlayerMP player) {
        IAEItemStack slotItem = null;
        if (this.getTargetStack() instanceof IAEItemStack ais) {
            slotItem = this.getAvailableStack(ais) instanceof IAEItemStack available ? available : null;
        }

        final ItemStack tempHand = player.inventory.getItemStack();
        if (tempHand != null && tempHand.getItem() instanceof ItemMEStackPacket) {
            if (this.getPowerSource() == null) return;
            final IAEStack<?> tempAes = ItemMEStackPacket.toAEStack(tempHand);
            if (tempAes == null) return;
            if (this.getVisibleKey(tempAes) == null) return;

            player.inventory.setItemStack(null);
            this.updateHeld(player);

            final IAEStack<?> res = this.insertStackPowered(tempAes);

            if (res != null) Platform.handleLeftover(player, res);

            return;
        }

        switch (action) {
            case AUTO_CRAFT -> {} // handled in PacketMonitorableAction
            case SET_PIN -> {
                IAEStack<?> targetStack = getTargetStack();
                if (targetStack == null) return;
                AEKey key = targetStack.getKey();
                this.setPin(key, custom);
            }
            case UNSET_PIN -> {
                this.setPin(null, custom);
            }
            case SHIFT_CLICK -> { // shift left click
                if (this.getPowerSource() == null || slotItem == null) {
                    return;
                }

                IAEItemStack ais = slotItem.copy();
                ItemStack myItem = ais.getItemStack();
                ais.setStackSize(myItem.getMaxStackSize());
                myItem.stackSize = (int) ais.getStackSize();

                final InventoryAdaptor adaptor = InventoryAdaptor.getAdaptor(player, ForgeDirection.UNKNOWN);
                myItem = adaptor.simulateAdd(myItem);

                if (myItem != null) {
                    ais.setStackSize(ais.getStackSize() - myItem.stackSize);
                }

                ais = (IAEItemStack) this.extractStackPowered(ais);
                if (ais != null) {
                    adaptor.addItems(ais.getItemStack());
                }
            }
            case PICKUP_SINGLE, ROLL_UP -> { // shift right click, roll up
                if (this.getPowerSource() == null || slotItem == null) {
                    return;
                }

                final ItemStack hand = player.inventory.getItemStack();

                if (hand != null) {
                    if (hand.stackSize >= hand.getMaxStackSize()) return;
                    if (!Platform.isSameItemPrecise(slotItem.getItemStack(), hand)) return;
                }

                IAEItemStack ais = slotItem.copy();
                ais.setStackSize(1);
                ais = (IAEItemStack) this.extractStackPowered(ais);
                if (ais != null) {
                    final InventoryAdaptor ia = new AdaptorPlayerHand(player);

                    final ItemStack fail = ia.addItems(ais.getItemStack());
                    if (fail != null) {
                        this.insertStack(ais, Actionable.MODULATE);
                    }

                    this.updateHeld(player);
                }
            }
            case PICKUP_OR_SET_DOWN -> { // left click
                if (this.getPowerSource() == null) {
                    return;
                }

                ItemStack hand = player.inventory.getItemStack();
                if (hand == null) {
                    if (slotItem == null) return;

                    IAEItemStack ais = slotItem.copy();
                    this.pickupStoredItems(ais, player);
                } else {
                    IAEItemStack ais = AEApi.instance().storage().createItemStack(hand);
                    ais = (IAEItemStack) this.insertStackPowered(ais);
                    if (ais != null) {
                        player.inventory.setItemStack(ais.getItemStack());
                    } else {
                        player.inventory.setItemStack(null);
                    }
                    this.updateHeld(player);
                }
            }
            case SPLIT_OR_PLACE_SINGLE -> { // right click
                if (this.getPowerSource() == null) {
                    return;
                }

                ItemStack hand = player.inventory.getItemStack();
                if (hand == null) {
                    if (slotItem == null) return;

                    IAEItemStack ais = slotItem.copy();
                    this.splitStoredItems(ais, player);
                } else {
                    IAEItemStack ais = AEApi.instance().storage().createItemStack(player.inventory.getItemStack());
                    ais.setStackSize(1);
                    ais = (IAEItemStack) this.insertStackPowered(ais);
                    if (ais == null) {
                        final ItemStack is = player.inventory.getItemStack();
                        is.stackSize--;
                        if (is.stackSize <= 0) {
                            player.inventory.setItemStack(null);
                        }
                        this.updateHeld(player);
                    }
                }
            }
            case ROLL_DOWN -> {
                final ItemStack hand = player.inventory.getItemStack();
                if (this.getPowerSource() == null || hand == null) {
                    return;
                }

                IAEItemStack ais = AEItemStack.create(hand);
                ais.setStackSize(1);

                ais = (IAEItemStack) this.insertStackPowered(ais);
                if (ais == null) {
                    hand.stackSize--;
                    if (hand.stackSize <= 0) {
                        player.inventory.setItemStack(null);
                    }
                    this.updateHeld(player);
                }
            }
            case MOVE_REGION -> {
                if (slotItem == null) return;

                final long maxSize = slotItem.getItemStack().getMaxStackSize();
                final InventoryAdaptor adaptor = InventoryAdaptor.getAdaptor(player, ForgeDirection.UNKNOWN);
                while (true) {
                    IAEItemStack ais = slotItem.copy();
                    ais.setStackSize(maxSize);
                    ais = (IAEItemStack) this.getAvailableStack(ais);
                    if (ais != null && ais.getStackSize() > maxSize) {
                        ais.setStackSize(maxSize);
                    }

                    if (ais == null || ais.getStackSize() <= 0) break;

                    ItemStack myItem = ais.getItemStack();
                    myItem = adaptor.simulateAdd(myItem);

                    if (myItem != null) {
                        if (ais.getStackSize() == myItem.stackSize) break;
                        ais.setStackSize(ais.getStackSize() - myItem.stackSize);
                    }

                    ais = (IAEItemStack) this.extractStackPowered(ais);
                    if (ais == null || ais.getStackSize() <= 0) break;
                    adaptor.addItems(ais.getItemStack());
                }
            }
            case CREATIVE_DUPLICATE -> {
                if (player.capabilities.isCreativeMode && slotItem != null) {
                    final ItemStack is = slotItem.getItemStack();
                    is.stackSize = is.getMaxStackSize();
                    player.inventory.setItemStack(is);
                    this.updateHeld(player);
                }
            }
            case DRAIN_SINGLE_CONTAINER -> {
                ItemStack hand = player.inventory.getItemStack();
                if (hand == null) return;

                final IAEStackType type = getStackTypeForContainer(hand);
                if (type == null) return;

                if (hand.stackSize == 1) {
                    extractFromSingleFluidContainer(player, hand, type);
                } else {
                    IAEStack<?> stack = type.getStackFromContainerItem(hand);
                    if (stack == null) return;

                    long inserted = this.insertStack(stack, Actionable.SIMULATE);
                    if (inserted <= 0) return;

                    long amountToInject = inserted;

                    ObjectLongPair<ItemStack> simulated = type.drainStackFromContainer(
                            Platform.copyStackWithSizeOne(hand),
                            stack.setStackSize(amountToInject));
                    if (simulated.rightLong() == 0 || simulated.left() == null) return;

                    ItemStack result = simulated.left();

                    long modulateInserted = this
                            .insertStack(stack.setStackSize(simulated.rightLong()), Actionable.MODULATE);
                    final IAEStack<?> modulateLeftover = modulateInserted >= simulated.rightLong() ? null
                            : stack.copy().setStackSize(simulated.rightLong() - modulateInserted);

                    if (modulateLeftover != null) {
                        if (modulateLeftover.getStackSize() == simulated.rightLong()) return;

                        ObjectLongPair<ItemStack> modulateResult = type.fillContainer(result.copy(), modulateLeftover);
                        if (modulateResult.left() != null) result = modulateResult.left();

                        final long diff = modulateLeftover.getStackSize() - modulateResult.rightLong();
                        if (diff != 0) Platform.handleLeftover(player, modulateLeftover.copy().setStackSize(diff));
                    }

                    Platform.addToPlayerInvOrDrop(player, result);

                    hand.stackSize--;
                    this.updateHeld(player);
                }

            }
            case DRAIN_CONTAINERS -> {
                final ItemStack hand = player.inventory.getItemStack();

                final IAEStackType type = getStackTypeForContainer(hand);
                if (type == null) return;

                if (hand.stackSize == 1) {
                    extractFromSingleFluidContainer(player, hand, type);
                } else {
                    IAEStack<?> toInject = type.getStackFromContainerItem(hand);
                    if (toInject == null) return;

                    final long amountPerItem = toInject.getStackSize();
                    long toInjectAmount = amountPerItem * hand.stackSize;
                    toInject.setStackSize(toInjectAmount);
                    long injected = this.insertStack(toInject, Actionable.SIMULATE);
                    if (injected <= 0) return;

                    ItemStack cleared = hand.copy();
                    cleared.stackSize = 1;
                    cleared = type.clearFilledContainer(cleared);
                    if (cleared == null) return;

                    // If all stack in hand can be empty
                    if (injected == toInjectAmount && hand.stackSize <= cleared.getMaxStackSize()) {
                        toInject.setStackSize(toInjectAmount);

                        long modulateInserted = this.insertStack(toInject, Actionable.MODULATE);
                        IAEStack<?> modulateLeftover = modulateInserted >= toInjectAmount ? null
                                : toInject.copy().setStackSize(toInjectAmount - modulateInserted);
                        if (modulateLeftover != null) {
                            if (modulateLeftover.getStackSize() == toInjectAmount) return;

                            ObjectLongPair<ItemStack> modulateResult = type
                                    .fillContainer(cleared.copy(), modulateLeftover);
                            ItemStack result = modulateResult.left() != null ? modulateResult.left() : cleared.copy();

                            final long diff = modulateLeftover.getStackSize() - modulateResult.rightLong();
                            if (diff != 0) Platform.handleLeftover(player, modulateLeftover.copy().setStackSize(diff));

                            Platform.addToPlayerInvOrDrop(player, result);
                            hand.stackSize--;
                        }

                        cleared.stackSize = hand.stackSize;
                        player.inventory.setItemStack(cleared);
                        this.updateHeld(player);
                    }
                    // If partial stack in hand will be empty
                    else {
                        int stackSize = hand.stackSize;
                        for (int i = 0; i < stackSize; i++) {
                            toInject.setStackSize(amountPerItem);
                            injected = this.insertStack(toInject, Actionable.SIMULATE);
                            if (injected != amountPerItem) break;
                            toInject.setStackSize(amountPerItem);
                            ItemStack result = cleared.copy();

                            long modulateInserted = this.insertStack(toInject, Actionable.MODULATE);
                            final IAEStack<?> modulateLeftover = modulateInserted >= amountPerItem ? null
                                    : toInject.copy().setStackSize(amountPerItem - modulateInserted);
                            if (modulateLeftover != null) {
                                if (modulateLeftover.getStackSize() == amountPerItem) continue;

                                final ObjectLongPair<ItemStack> modulateResult = type
                                        .fillContainer(cleared.copy(), modulateLeftover);
                                if (modulateResult.left() != null) result = modulateResult.left();

                                final long diff = modulateLeftover.getStackSize() - modulateResult.rightLong();
                                if (diff != 0)
                                    Platform.handleLeftover(player, modulateLeftover.copy().setStackSize(diff));
                            }

                            Platform.addToPlayerInvOrDrop(player, result);

                            hand.stackSize--;
                        }
                        this.updateHeld(player);
                    }
                }
            }
            case FILL_SINGLE_CONTAINER -> {
                ItemStack hand = player.inventory.getItemStack();
                IAEStack<?> stackInSlot = this.getTargetStack();
                if (hand == null || stackInSlot == null) return;

                IAEStackType type = stackInSlot.getStackType();
                if (!type.isContainerItemForType(hand)) return;

                stackInSlot = this.getAvailableStack(stackInSlot);
                if (stackInSlot == null || stackInSlot.getStackSize() <= 0) return;

                if (hand.stackSize == 1) {
                    // Set filled item to player hand
                    fillSingleFluidContainer(player, hand, stackInSlot, type);
                } else {
                    // Insert filled item to player inventory
                    ItemStack itemToFill = hand.copy();
                    itemToFill.stackSize = 1;

                    ObjectLongPair<ItemStack> filledPair = type.fillContainer(itemToFill.copy(), stackInSlot);
                    ItemStack filledContainer = filledPair.left();
                    long filledAmount = filledPair.rightLong();
                    if (filledContainer == null || filledAmount <= 0) return;

                    final IAEStack<?> modulateResult = this
                            .extractStackReturning(stackInSlot.copy().setStackSize(filledAmount), Actionable.MODULATE);

                    if (modulateResult == null) return;

                    if (modulateResult.getStackSize() != filledAmount) {
                        final ObjectLongPair<ItemStack> filled = type.fillContainer(itemToFill, modulateResult);
                        filledContainer = filled.left();

                        final long diff = modulateResult.getStackSize() - filled.rightLong();
                        if (diff != 0) {
                            final IAEStack<?> injectLeftover = this.insertStackReturningLeftover(
                                    modulateResult.copy().setStackSize(diff),
                                    Actionable.MODULATE);
                            if (injectLeftover != null) Platform.handleLeftover(player, injectLeftover);
                        }

                        if (filledContainer == null) return;
                    }

                    Platform.addToPlayerInvOrDrop(player, filledContainer);

                    hand.stackSize--;
                    this.updateHeld(player);
                }
            }
            case FILL_CONTAINERS -> {
                ItemStack hand = player.inventory.getItemStack();
                IAEStack<?> stackInSlot = this.getTargetStack();
                if (hand == null || stackInSlot == null) return;

                IAEStackType type = stackInSlot.getStackType();
                if (!type.isContainerItemForType(hand)) return;

                stackInSlot = this.getAvailableStack(stackInSlot);
                if (stackInSlot == null || stackInSlot.getStackSize() <= 0) return;

                // Set filled item to player hand
                if (hand.stackSize == 1) {
                    fillSingleFluidContainer(player, hand, stackInSlot, type);
                } else {
                    long capacity = type.getContainerItemCapacity(hand, stackInSlot);
                    if (capacity <= 0) return;

                    ObjectLongPair<ItemStack> fullFilledPair = type.fillContainer(
                            Platform.copyStackWithSizeOne(hand),
                            stackInSlot.copy().setStackSize(Long.MAX_VALUE));
                    ItemStack fullFilledContainer = fullFilledPair.left();
                    if (fullFilledContainer == null) return;

                    if (fullFilledContainer.getMaxStackSize() >= hand.stackSize
                            && capacity * hand.stackSize <= stackInSlot.getStackSize()) {
                        // Fill all item in player hand
                        final IAEStack<?> stackToFill = this.extractStackReturning(
                                stackInSlot.copy().setStackSize(capacity * hand.stackSize),
                                Actionable.MODULATE);
                        if (stackToFill == null) return;

                        if (stackToFill.getStackSize() == capacity * hand.stackSize) {
                            fullFilledContainer.stackSize = hand.stackSize;
                            player.inventory.setItemStack(fullFilledContainer);
                        }
                        // If the amount extracted from the network is not enough to fill all container
                        else {
                            final ObjectLongPair<ItemStack> filled = type
                                    .fillContainer(Platform.copyStackWithSizeOne(hand), stackToFill);
                            if (filled.left() != null && filled.rightLong() != 0) {
                                final int filledContainerNum = (int) (stackToFill.getStackSize() / filled.rightLong());
                                Platform.addToPlayerInvOrDrop(
                                        player,
                                        Platform.copyStackWithSize(filled.left(), filledContainerNum));
                                hand.stackSize -= filledContainerNum;
                                stackToFill.decStackSize(filled.rightLong() * filledContainerNum);

                                final ObjectLongPair<ItemStack> filled2 = type
                                        .fillContainer(Platform.copyStackWithSizeOne(hand), stackToFill);
                                if (filled2.left() != null && filled2.rightLong() != 0) {
                                    Platform.addToPlayerInvOrDrop(player, filled2.left());
                                    hand.stackSize -= 1;
                                    if (hand.stackSize <= 0) player.inventory.setItemStack(null);
                                    stackToFill.decStackSize(filled2.rightLong());
                                }
                            }

                            if (stackToFill.getStackSize() > 0) {
                                final IAEStack<?> injectLeftover = this
                                        .insertStackReturningLeftover(stackToFill, Actionable.MODULATE);
                                if (injectLeftover != null) Platform.handleLeftover(player, injectLeftover);
                            }
                        }

                        this.updateHeld(player);
                    } else {
                        // Set all filled item to player hand
                        IAEStack<?> aes = stackInSlot.copy();
                        int stackSize = hand.stackSize;
                        for (int i = 0; i < stackSize; i++) {
                            ItemStack itemToFill = hand.copy();
                            itemToFill.stackSize = 1;

                            ObjectLongPair<ItemStack> filledPair = type.fillContainer(itemToFill, aes.copy());
                            ItemStack filledContainer = filledPair.left();
                            long filledAmount = filledPair.rightLong();
                            if (filledContainer == null || filledAmount <= 0) break;

                            long amountBeforeExtract = aes.getStackSize();
                            final IAEStack<?> modulateResult = this
                                    .extractStackReturning(aes.setStackSize(filledAmount), Actionable.MODULATE);
                            aes.setStackSize(amountBeforeExtract - filledAmount);
                            if (modulateResult == null) break;

                            if (modulateResult.getStackSize() != filledAmount) {
                                final ObjectLongPair<ItemStack> filled = type
                                        .fillContainer(itemToFill.copy(), modulateResult);
                                filledContainer = filled.left();

                                final long diff = modulateResult.getStackSize() - filled.rightLong();
                                if (diff != 0) {
                                    final IAEStack<?> injectLeftover = this.insertStackReturningLeftover(
                                            modulateResult.copy().setStackSize(diff),
                                            Actionable.MODULATE);
                                    if (injectLeftover != null) Platform.handleLeftover(player, injectLeftover);
                                }

                                if (filledContainer == null) break;

                                aes.setStackSize(0);
                            }

                            if (hand.stackSize - 1 == 0) player.inventory.setItemStack(filledContainer);
                            else Platform.addToPlayerInvOrDrop(player, filledContainer);

                            hand.stackSize--;
                            if (aes.getStackSize() <= 0) break;
                        }
                        this.updateHeld(player);
                    }
                }
            }
            case CONTAINER_QUICK_TRANSFER -> {
                if (custom < 0 || custom >= this.inventorySlots.size() || this.getPowerSource() == null) return;

                Slot slot = this.inventorySlots.get(custom);
                if (!(slot instanceof AppEngSlot appEngSlot) || !appEngSlot.isPlayerSide()) return;

                ItemStack stackInSlot = slot.getStack();
                if (stackInSlot == null) return;

                final int stackSize = stackInSlot.stackSize;
                stackInSlot = stackInSlot.copy();
                stackInSlot.stackSize = 1;

                for (IAEStackType<?> type : AEStackTypeRegistry.getAllTypes()) {
                    if (type.isContainerItemForType(stackInSlot)) {
                        IAEStack<?> stack = type.getStackFromContainerItem(stackInSlot);
                        if (stack == null) return;
                        stack.setStackSize(stack.getStackSize() * stackSize);

                        if (this.getVisibleKey(stack) == null) return;

                        IAEStack<?> result = this.insertStackPowered(stack, Actionable.SIMULATE);

                        if (result == null) {
                            ItemStack clearedContainer = type.clearFilledContainer(stackInSlot);
                            if (clearedContainer == null || clearedContainer.getMaxStackSize() < stackSize) return;

                            clearedContainer.stackSize = stackSize;

                            IAEStack<?> leftover = this.insertStackPowered(stack, Actionable.MODULATE);

                            if (leftover != null) {
                                if (leftover.getStackSize() == stack.getStackSize()) return;

                                Platform.handleLeftover(player, leftover);
                            }

                            slot.putStack(clearedContainer);
                        }
                    }
                }
            }
        }
    }

    protected void pickupStoredItems(IAEItemStack ais, EntityPlayerMP player) {
        ais.setStackSize(ais.getItemStack().getMaxStackSize());
        ais = (IAEItemStack) this.extractStackPowered(ais);
        if (ais != null) {
            player.inventory.setItemStack(ais.getItemStack());
        } else {
            player.inventory.setItemStack(null);
        }
        this.updateHeld(player);
    }

    protected void splitStoredItems(IAEItemStack ais, EntityPlayerMP player) {
        final long maxSize = ais.getItemStack().getMaxStackSize();
        ais.setStackSize(maxSize);
        ais = (IAEItemStack) this.getAvailableStack(ais);

        if (ais != null) {
            final long stackSize = Math.min(maxSize, ais.getStackSize());
            ais.setStackSize((stackSize + 1) >> 1);
            ais = (IAEItemStack) this.extractStackPowered(ais);
        }

        if (ais != null) {
            player.inventory.setItemStack(ais.getItemStack());
        } else {
            player.inventory.setItemStack(null);
        }
        this.updateHeld(player);
    }

    @Nullable
    private IAEStackType<?> getStackTypeForContainer(final ItemStack itemStack) {
        if (itemStack == null) return null;

        for (IAEStackType<?> type : AEStackTypeRegistry.getAllTypes()) {
            if (type.isContainerItemForType(itemStack)) {
                return type;
            }
        }
        return null;
    }

    @SuppressWarnings({ "unchecked", "rawtypes" })
    private void fillSingleFluidContainer(EntityPlayerMP player, ItemStack hand, IAEStack<?> stack,
            final IAEStackType type) {
        ObjectLongPair<ItemStack> filledPair = type.fillContainer(hand.copy(), stack);

        ItemStack filledContainer = filledPair.left();
        long filledAmount = filledPair.rightLong();
        if (filledContainer == null || filledAmount <= 0) return;

        IAEStack<?> modulateResult = this
                .extractStackReturning(stack.copy().setStackSize(filledAmount), Actionable.MODULATE);
        if (modulateResult == null) return;
        if (modulateResult.getStackSize() != filledAmount) {
            ObjectLongPair<ItemStack> filled = type.fillContainer(hand.copy(), modulateResult);
            filledContainer = filled.left();

            final long diff = modulateResult.getStackSize() - filled.rightLong();
            if (diff != 0) {
                final IAEStack<?> injectLeftover = this
                        .insertStackReturningLeftover(modulateResult.copy().setStackSize(diff), Actionable.MODULATE);
                if (injectLeftover != null) Platform.handleLeftover(player, injectLeftover);
            }

            if (filledContainer == null) return;
        }

        player.inventory.setItemStack(filledContainer);
        this.updateHeld(player);
    }

    @SuppressWarnings({ "unchecked", "rawtypes" })
    private void extractFromSingleFluidContainer(EntityPlayerMP player, ItemStack hand, final IAEStackType type) {
        IAEStack<?> stack = type.getStackFromContainerItem(hand);
        if (stack == null) return;

        long inserted = this.insertStack(stack, Actionable.SIMULATE);
        if (inserted <= 0) return;

        long amountToInject = inserted;

        ObjectLongPair<ItemStack> simulated = type
                .drainStackFromContainer(hand.copy(), stack.setStackSize(amountToInject));
        if (simulated.rightLong() == 0 || simulated.left() == null) return;
        ItemStack result = simulated.left();

        long modulateInserted = this.insertStack(stack.setStackSize(simulated.rightLong()), Actionable.MODULATE);
        final IAEStack<?> modulateLeftover = modulateInserted >= simulated.rightLong() ? null
                : stack.copy().setStackSize(simulated.rightLong() - modulateInserted);
        if (modulateLeftover != null) {
            if (modulateLeftover.getStackSize() == simulated.rightLong()) return;

            final ObjectLongPair<ItemStack> filled = type.fillContainer(result, modulateLeftover);
            if (filled.left() != null) result = filled.left();

            final long leftoverAmount = modulateLeftover.getStackSize() - filled.rightLong();
            if (leftoverAmount != 0)
                Platform.handleLeftover(player, modulateLeftover.copy().setStackSize(leftoverAmount));
        }

        player.inventory.setItemStack(result);
        this.updateHeld(player);
    }

    @Override
    public ItemStack transferStackInSlot(EntityPlayer p, int idx) {
        if (Platform.isClient()) {
            return null;
        }

        final AppEngSlot clickSlot = (AppEngSlot) this.inventorySlots.get(idx); // require AE SLots!

        if (!this.isValidSrcSlotForTransfer(clickSlot)) {
            return null;
        }

        ItemStack result = super.transferStackInSlot(p, idx);

        if (result == null && clickSlot != null && clickSlot.getHasStack() && clickSlot.isPlayerSide()) {
            ItemStack tis = clickSlot.getStack();
            tis = this.shiftStoreItem(tis);
            clickSlot.putStack(tis);
            this.detectAndSendChanges();
        }

        return null;
    }

    protected ItemStack shiftStoreItem(@Nonnull final ItemStack input) {
        if (this.getPowerSource() == null) return input;

        if (input.getItem() instanceof ItemMEStackPacket) {
            final IAEStack<?> tempAes = ItemMEStackPacket.toAEStack(input);
            if (tempAes == null) return null;
            if (this.getVisibleKey(tempAes) == null) return input;

            final IAEStack<?> res = this.insertStackPowered(tempAes);

            if (res != null) {
                final ItemStack stackPacket = AEApi.instance().definitions().items().itemMEStackPacket().maybeStack(1)
                        .get();
                Platform.writeStackNBT(res, ItemStackNBT.get(stackPacket));
                return stackPacket;
            } else {
                return null;
            }
        }

        final IAEItemStack ais = (IAEItemStack) this
                .insertStackPowered(AEApi.instance().storage().createItemStack(input));
        if (ais == null) {
            return null;
        }
        return ais.getItemStack();
    }
}
