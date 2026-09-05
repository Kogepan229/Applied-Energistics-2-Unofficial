/*
 * This file is part of Applied Energistics 2. Copyright (c) 2013 - 2015, AlgorithmX2, All rights reserved. Applied
 * Energistics 2 is free software: you can redistribute it and/or modify it under the terms of the GNU Lesser General
 * Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any
 * later version. Applied Energistics 2 is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY;
 * without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU Lesser General
 * Public License for more details. You should have received a copy of the GNU Lesser General Public License along with
 * Applied Energistics 2. If not, see <http://www.gnu.org/licenses/lgpl>.
 */

package appeng.parts.misc;

import static appeng.util.Platform.isAE2FCLoaded;
import static appeng.util.Platform.readStackNBT;
import static appeng.util.Platform.writeStackNBT;
import static appeng.util.item.AEFluidStackType.FLUID_STACK_TYPE;
import static appeng.util.item.AEItemStackType.ITEM_STACK_TYPE;

import java.util.Collections;

import net.minecraft.client.renderer.RenderBlocks;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.Vec3;
import net.minecraftforge.common.util.Constants.NBT;
import net.minecraftforge.common.util.ForgeDirection;

import org.jspecify.annotations.Nullable;

import com.glodblock.github.common.item.ItemFluidPacket;
import com.gtnewhorizon.gtnhlib.capability.Capabilities;

import appeng.api.AEApi;
import appeng.api.config.AccessRestriction;
import appeng.api.config.ExtractionMode;
import appeng.api.config.FuzzyMode;
import appeng.api.config.IncludeExclude;
import appeng.api.config.Settings;
import appeng.api.config.StorageFilter;
import appeng.api.config.Upgrades;
import appeng.api.config.YesNo;
import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import appeng.api.networking.events.MENetworkChannelsChanged;
import appeng.api.networking.events.MENetworkEventSubscribe;
import appeng.api.networking.events.MENetworkPowerStatusChange;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.networking.security.MachineSource;
import appeng.api.networking.storage.IStorageGrid;
import appeng.api.networking.ticking.ITickManager;
import appeng.api.networking.ticking.TickRateModulation;
import appeng.api.networking.ticking.TickingRequest;
import appeng.api.parts.IPartCollisionHelper;
import appeng.api.parts.IPartHost;
import appeng.api.parts.IPartRenderHelper;
import appeng.api.parts.IStorageBus;
import appeng.api.parts.PartItemStack;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AEKeyType;
import appeng.api.storage.AmountIndexedStorage;
import appeng.api.storage.IExternalStorageHandler;
import appeng.api.storage.IMENetworkStorageAccess;
import appeng.api.storage.IMEStorageAccess;
import appeng.api.storage.IStorageProvider;
import appeng.api.storage.IStorageScanProvider;
import appeng.api.storage.MEStorage;
import appeng.api.storage.NetworkStorageAccess;
import appeng.api.storage.ObservableStorage;
import appeng.api.storage.StorageMountOptions;
import appeng.api.storage.StorageMounts;
import appeng.api.storage.StorageName;
import appeng.api.storage.StorageScanTargets;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.storage.data.IAEStack;
import appeng.api.storage.data.IAEStackType;
import appeng.api.util.IConfigManager;
import appeng.client.texture.CableBusTextures;
import appeng.core.AELog;
import appeng.core.settings.TickRates;
import appeng.core.stats.Achievements;
import appeng.core.sync.GuiBridge;
import appeng.helpers.IInterfaceHost;
import appeng.helpers.Reflected;
import appeng.integration.IntegrationType;
import appeng.me.GridAccessException;
import appeng.me.storage.ExternalFluidStorage;
import appeng.me.storage.ExternalItemStorage;
import appeng.me.storage.ExternalStorageChangeNotifier;
import appeng.me.storage.NetworkStorage;
import appeng.me.storage.NullMEStorage;
import appeng.me.storage.StorageBusStorage;
import appeng.me.storage.TickingMEStorage;
import appeng.parts.automation.PartUpgradeable;
import appeng.tile.inventory.IAEStackInventory;
import appeng.transformer.annotations.Integration.Method;
import appeng.util.Platform;
import appeng.util.prioritylist.DefaultPriorityList;
import appeng.util.prioritylist.IPartitionList;
import appeng.util.prioritylist.KeyFilter;
import appeng.util.prioritylist.OreKeyFilter;
import buildcraft.api.transport.IPipeTile.PipeType;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;

public class PartStorageBus extends PartUpgradeable implements IStorageBus, IStorageProvider, IStorageScanProvider {

    private final BaseActionSource mySrc;
    private final IAEStackInventory config = new IAEStackInventory(this, 63) {

        @Override
        public void putAEStackInSlot(int n, IAEStack<?> aes) {
            super.putAEStackInSlot(n, aes);

            if (n >= 18 && (n < (18 + getInstalledUpgrades(Upgrades.CAPACITY) * 9))) {
                filterCache[n - 18] = aes;
            }

            resetCache(true);
        }
    };

    private boolean needSyncGUI = false;
    // represents the 45 optional slots unlockable with a Storage Card
    private final IAEStack<?>[] filterCache = new IAEStack<?>[63 - 18];
    private int priority = 0;
    private boolean cached = false;
    private TickingMEStorage monitor = null;
    private final StorageBusStorage mountedStorage = new StorageBusStorage();
    private AmountIndexedStorage connectedStorage = NullMEStorage.INSTANCE;
    private @Nullable NetworkStorage linkedNetwork = null;
    private boolean storageMounted = false;
    private int mountedPriority = 0;
    private boolean mountedSticky = false;
    private int handlerHash = 0;
    private boolean wasActive = false;
    private byte resetCacheLogic = 0;
    private String oreFilterString = "";
    private String previousOreFilterString = "";

    @Reflected
    public PartStorageBus(final ItemStack is) {
        super(is);
        this.getConfigManager().registerSetting(Settings.ACCESS, AccessRestriction.READ_WRITE);
        this.getConfigManager().registerSetting(Settings.EXTRACTION_MODE, ExtractionMode.LOOSE);
        this.getConfigManager().registerSetting(Settings.FUZZY_MODE, FuzzyMode.IGNORE_ALL);
        this.getConfigManager().registerSetting(Settings.STORAGE_FILTER, StorageFilter.EXTRACTABLE_ONLY);
        this.getConfigManager().registerSetting(Settings.STICKY_MODE, YesNo.NO);
        this.mySrc = new MachineSource(this);
        if (is.getTagCompound() != null) {
            NBTTagCompound tag = is.getTagCompound();
            if (tag.hasKey("priority")) {
                priority = tag.getInteger("priority");
            }
            if (tag.hasKey("config")) {
                config.readFromNBT(tag, "config");
            }
            if (tag.hasKey("filter")) {
                previousOreFilterString = tag.getString("filter");
            }
            if (tag.hasKey("filterCache")) {
                NBTTagCompound tagCompound = tag.getCompoundTag("filterCache");
                readFilterCache(tagCompound);
            }
            if (tag.hasKey("configManager")) {
                NBTTagCompound configManagerTag = tag.getCompoundTag("configManager");
                final IConfigManager manager = this.getConfigManager();
                manager.readFromNBT(configManagerTag);
            }
            String customName = null; // DisplayName is cached because it is stored on the nbt.
            if (is.hasDisplayName()) customName = is.getDisplayName();
            // if we don't do this, the tag will stick forever to the storage bus, as it's never cleaned up,
            // even when the item is broken with a pickaxe
            this.is.setTagCompound(null);
            if (customName != null) this.setCustomName(customName);
        }
    }

    @Override
    public ItemStack getItemStack(final PartItemStack type) {
        if (type == PartItemStack.Wrench) {
            final NBTTagCompound tag = new NBTTagCompound();

            if (!this.config.isEmpty()) this.config.writeToNBT(tag, "config");
            if (this.priority != 0) tag.setInteger("priority", this.priority);
            if (!this.oreFilterString.isEmpty()) tag.setString("filter", this.oreFilterString);

            final NBTTagCompound tagCompound = new NBTTagCompound();
            writeFilterCache(tagCompound);
            tag.setTag("filterCache", tagCompound);

            final NBTTagCompound configManagerTag = new NBTTagCompound();
            this.getConfigManager().writeToNBT(configManagerTag);
            tag.setTag("configManager", configManagerTag);

            final ItemStack copy = this.is.copy();
            copy.setTagCompound(tag);
            if (this.hasCustomName()) copy.setStackDisplayName(this.getCustomName());
            return copy;
        }
        return super.getItemStack(type);
    }

    @Override
    @MENetworkEventSubscribe
    public void powerRender(final MENetworkPowerStatusChange c) {
        this.updateStatus();
    }

    @Override
    @MENetworkEventSubscribe
    public void chanRender(final MENetworkChannelsChanged changedChannels) {
        this.updateStatus();
    }

    private void updateStatus() {
        final boolean currentActive = this.getProxy().isActive();
        if (this.wasActive != currentActive) {
            this.wasActive = currentActive;
            IStorageProvider.requestUpdate(this.getProxy().getNode());
            this.getHost().markForUpdate();
        }
    }

    @MENetworkEventSubscribe
    public void updateChannels(final MENetworkChannelsChanged changedChannels) {
        this.updateStatus();
    }

    @Override
    protected int getUpgradeSlots() {
        return 5;
    }

    @Override
    public void updateSetting(final IConfigManager manager, final Enum settingName, final Enum newValue) {
        IPartHost host = this.getHost();
        if (host != null) {
            this.resetCache(true);
            this.getHost().markForSave();
        }
    }

    @Override
    public void upgradesChanged() {
        super.upgradesChanged();
        if (getInstalledUpgrades(Upgrades.ORE_FILTER) == 0) this.oreFilterString = "";
        else if (this.oreFilterString.isEmpty()) this.oreFilterString = previousOreFilterString;

        for (int x = 0; x < (this.getInstalledUpgrades(Upgrades.CAPACITY) * 9); x++) {
            final IAEStack<?> aes = filterCache[x];
            if (aes != null) this.config.putAEStackInSlot(x + 18, aes);
        }
        needSyncGUI = true;

        this.resetCache(true);
    }

    @Override
    public boolean needSyncGUI() {
        return this.needSyncGUI;
    }

    @Override
    public void setNeedSyncGUI(boolean needSyncGUI) {
        this.needSyncGUI = needSyncGUI;
    }

    private void readFilterCache(NBTTagCompound tagCompound) {
        for (int x = 0; x < filterCache.length; x++) {
            final String key = "#" + x;
            if (tagCompound.hasKey(key, NBT.TAG_COMPOUND)) {
                NBTTagCompound isTag = tagCompound.getCompoundTag(key);
                filterCache[x] = readStackNBT(isTag, true);
            } else {
                filterCache[x] = null;
            }
        }
    }

    private void writeFilterCache(NBTTagCompound tagCompound) {
        for (int x = 0; x < filterCache.length; x++) {
            if (filterCache[x] != null) {
                NBTTagCompound isTag = new NBTTagCompound();
                writeStackNBT(filterCache[x], isTag, true);
                tagCompound.setTag("#" + x, isTag);
            }
        }
    }

    @Override
    public void readFromNBT(final NBTTagCompound data) {
        super.readFromNBT(data);
        this.config.readFromNBT(data, "config");
        this.priority = data.getInteger("priority");
        this.oreFilterString = data.getString("filter");
        final NBTTagCompound filterCacheTag = data.getCompoundTag("filterCache");
        if (data.hasKey("customName")) this.setCustomName(data.getString("customName"));
        readFilterCache(filterCacheTag);
    }

    @Override
    public void writeToNBT(final NBTTagCompound data) {
        super.writeToNBT(data);
        this.config.writeToNBT(data, "config");
        data.setInteger("priority", this.priority);
        data.setString("filter", this.oreFilterString);
        final NBTTagCompound tagCompound = new NBTTagCompound();
        if (this.hasCustomName()) data.setString("customName", this.getCustomName());
        writeFilterCache(tagCompound);
        data.setTag("filterCache", tagCompound);
    }

    private void resetCache(final boolean fullReset) {
        if (this.getHost() == null || this.getHost().getTile() == null
                || this.getHost().getTile().getWorldObj() == null
                || this.getHost().getTile().getWorldObj().isRemote) {
            return;
        }

        if (fullReset) {
            this.resetCacheLogic = 2;
        } else {
            this.resetCacheLogic = 1;
        }

        try {
            this.getProxy().getTick().alertDevice(this.getProxy().getNode());
        } catch (final GridAccessException e) {
            // :P
        }
    }

    @Override
    public void getBoxes(final IPartCollisionHelper bch) {
        bch.addBox(3, 3, 15, 13, 13, 16);
        bch.addBox(2, 2, 14, 14, 14, 15);
        bch.addBox(5, 5, 12, 11, 11, 14);
    }

    @Override
    @SideOnly(Side.CLIENT)
    public void renderInventory(final IPartRenderHelper rh, final RenderBlocks renderer) {
        rh.setTexture(
                CableBusTextures.PartStorageSides.getIcon(),
                CableBusTextures.PartStorageSides.getIcon(),
                CableBusTextures.PartStorageBack.getIcon(),
                this.getItemStack().getIconIndex(),
                CableBusTextures.PartStorageSides.getIcon(),
                CableBusTextures.PartStorageSides.getIcon());

        rh.setBounds(3, 3, 15, 13, 13, 16);
        rh.renderInventoryBox(renderer);

        rh.setBounds(2, 2, 14, 14, 14, 15);
        rh.renderInventoryBox(renderer);

        rh.setBounds(5, 5, 12, 11, 11, 14);
        rh.renderInventoryBox(renderer);
    }

    @Override
    @SideOnly(Side.CLIENT)
    public void renderStatic(final int x, final int y, final int z, final IPartRenderHelper rh,
            final RenderBlocks renderer) {
        this.setRenderCache(rh.useSimplifiedRendering(x, y, z, this, this.getRenderCache()));
        rh.setTexture(
                CableBusTextures.PartStorageSides.getIcon(),
                CableBusTextures.PartStorageSides.getIcon(),
                CableBusTextures.PartStorageBack.getIcon(),
                this.getItemStack().getIconIndex(),
                CableBusTextures.PartStorageSides.getIcon(),
                CableBusTextures.PartStorageSides.getIcon());

        rh.setBounds(3, 3, 15, 13, 13, 16);
        rh.renderBlock(x, y, z, renderer);

        rh.setBounds(2, 2, 14, 14, 14, 15);
        rh.renderBlock(x, y, z, renderer);

        rh.setTexture(
                CableBusTextures.PartStorageSides.getIcon(),
                CableBusTextures.PartStorageSides.getIcon(),
                CableBusTextures.PartStorageBack.getIcon(),
                this.getItemStack().getIconIndex(),
                CableBusTextures.PartStorageSides.getIcon(),
                CableBusTextures.PartStorageSides.getIcon());

        rh.setBounds(5, 5, 12, 11, 11, 13);
        rh.renderBlock(x, y, z, renderer);

        rh.setTexture(
                CableBusTextures.PartMonitorSidesStatus.getIcon(),
                CableBusTextures.PartMonitorSidesStatus.getIcon(),
                CableBusTextures.PartMonitorBack.getIcon(),
                this.getItemStack().getIconIndex(),
                CableBusTextures.PartMonitorSidesStatus.getIcon(),
                CableBusTextures.PartMonitorSidesStatus.getIcon());

        rh.setBounds(5, 5, 13, 11, 11, 14);
        rh.renderBlock(x, y, z, renderer);

        this.renderLights(x, y, z, rh, renderer);
    }

    @Override
    public void onNeighborChanged() {
        this.resetCache(true);
    }

    @Override
    public int cableConnectionRenderTo() {
        return 4;
    }

    @Override
    public boolean onPartActivate(final EntityPlayer player, final Vec3 pos) {
        if (!player.isSneaking()) {
            if (Platform.isClient()) {
                return true;
            }

            Platform.openGUI(player, this.getHost().getTile(), this.getSide(), GuiBridge.GUI_STORAGEBUS);
            return true;
        }

        return false;
    }

    @Override
    public TickingRequest getTickingRequest(final IGridNode node) {
        return new TickingRequest(
                TickRates.StorageBus.getMin(),
                TickRates.StorageBus.getMax(),
                this.monitor == null,
                true);
    }

    @Override
    public TickRateModulation tickingRequest(final IGridNode node, final int ticksSinceLastCall) {
        if (this.resetCacheLogic != 0) {
            this.resetCache();
        }

        if (this.monitor != null) {
            return pollConnectedStorage();
        }

        return TickRateModulation.SLEEP;
    }

    private void resetCache() {
        this.resetCacheLogic = 0;

        this.cached = false;

        final boolean wasConnected = this.hasConnectedStorage();
        final NetworkStorage previousLinkedNetwork = this.mountedStorage.getLinkedNetwork();
        this.getConnectedStorage();

        pollConnectedStorage();

        if (wasConnected != this.hasConnectedStorage() || this.hasConnectedStorage() != this.storageMounted
                || previousLinkedNetwork != this.mountedStorage.getLinkedNetwork()
                || this.mountedPriority != this.priority
                || this.mountedSticky != this.isSticky()) {
            IStorageProvider.requestUpdate(this.getProxy().getNode());
        }
    }

    /**
     *
     * @return Subnet grid if found, null if not connected to a grid different from self
     */
    public IGrid getConnectedGrid() {
        try {
            IGrid currentGrid = this.getProxy().getGrid();
            TileEntity target = this.getAdjacentTile();
            IMENetworkStorageAccess storageAccess = Capabilities
                    .getCapability(target, IMENetworkStorageAccess.class, this.getSide().getOpposite());
            if (storageAccess != null) {
                NetworkStorageAccess storage = storageAccess.getNetworkStorage(this.mySrc);
                IGrid connectedGrid = storage == null ? null : storage.networkStorage().getGrid();
                if (connectedGrid != null && connectedGrid != currentGrid) {
                    return connectedGrid;
                }
            }
        } catch (GridAccessException e) {
            return null;
        }
        return null;
    }

    @Override
    public MEStorage getConnectedStorage() {
        if (this.cached) {
            this.applyStorageSettings();
            return this.connectedStorage;
        }

        final boolean wasSleeping = this.monitor == null;

        this.cached = true;
        final TileEntity target = this.getAdjacentTile();

        final int newHandlerHash = getStorageHandlerHash(target);

        if (this.handlerHash == newHandlerHash && this.handlerHash != 0) {
            this.applyStorageSettings();
            return this.connectedStorage;
        }

        this.handlerHash = newHandlerHash;
        clearExternalStorageChangeListener(this.connectedStorage);
        this.connectedStorage = NullMEStorage.INSTANCE;
        this.linkedNetwork = null;
        this.monitor = null;
        if (target != null) {
            AEKeyType keyType = this.getKeyType();
            if (keyType != null) {
                final ConnectedStorage connectedStorage = this
                        .resolveConnectedStorage(target, this.getSide().getOpposite(), keyType);

                if (connectedStorage != null) {
                    this.checkInterfaceVsStorageBus(target, this.getSide().getOpposite());
                    this.connectedStorage = connectedStorage.storage;
                    this.linkedNetwork = connectedStorage.linkedNetwork;

                    StorageFilter storageFilter = (StorageFilter) this.getConfigManager()
                            .getSetting(Settings.STORAGE_FILTER);
                    if (this.connectedStorage instanceof ExternalItemStorage itemStorage) {
                        itemStorage.setMode(storageFilter);
                    }
                    if (this.connectedStorage instanceof ExternalFluidStorage fluidStorage) {
                        fluidStorage.setMode(storageFilter);
                    }
                    if (this.connectedStorage instanceof ExternalStorageChangeNotifier changeNotifier) {
                        changeNotifier.setChangeListener(this::alertStorageMonitor);
                    }
                    if (this.connectedStorage instanceof TickingMEStorage tickingStorage) {
                        this.monitor = tickingStorage;
                    }
                }
            }
        }
        this.applyStorageSettings();

        // update sleep state...
        if (wasSleeping != (this.monitor == null)) {
            try {
                final ITickManager tm = this.getProxy().getTick();
                if (this.monitor == null) {
                    tm.sleepDevice(this.getProxy().getNode());
                } else {
                    tm.wakeDevice(this.getProxy().getNode());
                }
            } catch (final GridAccessException e) {
                // :(
            }
        }

        return this.connectedStorage;
    }

    private TickRateModulation pollConnectedStorage() {
        TickingMEStorage currentMonitor = this.monitor;
        if (currentMonitor == null) {
            return TickRateModulation.SLEEP;
        }

        TickRateModulation result = currentMonitor.onTick(this.mountedStorage.getPollChangeSink());
        if (result != TickRateModulation.URGENT && hasActiveStoragePollConsumers()) {
            result = TickRateModulation.FASTER;
        }
        if (AELog.isDebugLogEnabled()) {
            this.mountedStorage.validatePolledExternalStorageSnapshot(this.connectedStorage);
        }
        return result;
    }

    private boolean hasActiveStoragePollConsumers() {
        try {
            IStorageGrid storageGrid = this.getProxy().getStorage();
            return storageGrid.hasActiveStoragePollConsumers();
        } catch (final GridAccessException e) {
            return false;
        }
    }

    private static void clearExternalStorageChangeListener(MEStorage storage) {
        if (storage instanceof ExternalStorageChangeNotifier changeNotifier) {
            changeNotifier.setChangeListener(null);
        }
    }

    private void alertStorageMonitor() {
        try {
            this.getProxy().getTick().alertDevice(this.getProxy().getNode());
        } catch (final GridAccessException e) {
            // :P
        }
    }

    private AEKeyType getKeyType() {
        return AEKeyType.fromId(this.getStackType().getId());
    }

    private ConnectedStorage resolveConnectedStorage(TileEntity target, ForgeDirection side, AEKeyType keyType) {
        ConnectedStorage capabilityStorage = this.getCapabilityStorage(target, side, keyType);
        if (capabilityStorage != null) {
            return capabilityStorage;
        }

        final IExternalStorageHandler esh = AEApi.instance().registries().externalStorage()
                .getHandler(target, side, keyType, this.mySrc);
        ObservableStorage storage = esh == null ? null : esh.getStorage(target, side, keyType, this.mySrc);
        return storage == null ? null : ConnectedStorage.local(storage);
    }

    private @Nullable ConnectedStorage getCapabilityStorage(TileEntity target, ForgeDirection side, AEKeyType keyType) {
        IMENetworkStorageAccess networkAccess = Capabilities.getCapability(target, IMENetworkStorageAccess.class, side);
        if (networkAccess != null) {
            NetworkStorageAccess storage = networkAccess.getNetworkStorage(this.mySrc);
            if (storage != null) {
                return ConnectedStorage.linked(storage.storage(), storage.networkStorage());
            }
        }

        IMEStorageAccess storageAccess = Capabilities.getCapability(target, IMEStorageAccess.class, side);
        if (storageAccess != null) {
            ObservableStorage storage = storageAccess.getStorage(keyType, this.mySrc);
            if (storage != null) {
                return ConnectedStorage.local(storage);
            }
        }

        return null;
    }

    private TileEntity getAdjacentTile() {
        final TileEntity self = this.getHost().getTile();
        final ForgeDirection side = this.getSide();
        return self.getWorldObj()
                .getTileEntity(self.xCoord + side.offsetX, self.yCoord + side.offsetY, self.zCoord + side.offsetZ);
    }

    private static int getStorageHandlerHash(@Nullable TileEntity target) {
        int hash = Platform.generateTileHash(target);
        if (hash != 0 || target == null) {
            return hash;
        }

        return System.identityHashCode(target);
    }

    @Override
    public void mountInventories(StorageMounts storageMounts) {
        this.storageMounted = false;

        if (!this.getProxy().isActive()) {
            return;
        }

        this.getConnectedStorage();
        if (!this.hasConnectedStorage()) {
            return;
        }

        storageMounts.mount(
                this.mountedStorage,
                StorageMountOptions.builder().priority(this.priority).sticky(this.isSticky())
                        .bridge(this.mountedStorage).build());
        this.storageMounted = true;
        this.mountedPriority = this.priority;
        this.mountedSticky = this.isSticky();
    }

    @Override
    public void collectStorageScanTargets(StorageScanTargets targets) {
        if (!this.storageMounted || !this.hasConnectedStorage()) {
            return;
        }
        targets.addPartitionedStorage(
                this.getPrimaryGuiIcon(),
                this.getStackType(),
                this.getAEInventoryByName(StorageName.CONFIG),
                this.getLocation());
    }

    private void applyStorageSettings() {
        this.mountedStorage.setDebugSource(this.getDebugSource());
        this.mountedStorage.setConnectedStorage(this.connectedStorage, this.linkedNetwork);

        final AccessRestriction currentAccess = (AccessRestriction) this.getConfigManager().getSetting(Settings.ACCESS);
        final IncludeExclude partitionMode = this.getInstalledUpgrades(Upgrades.INVERTER) > 0 ? IncludeExclude.BLACKLIST
                : IncludeExclude.WHITELIST;
        final IPartitionList partitionFilter = this.createPartitionList();
        final AEKeyType keyType = this.getKeyType();

        this.mountedStorage.setAccessRestriction(currentAccess);
        this.mountedStorage.setPartitionMode(partitionMode);
        this.mountedStorage.setStorageFilter(keyType == null ? KeyFilter.empty() : new KeyTypeFilter(keyType));
        this.mountedStorage.setInsertFilter(partitionFilter);
        this.mountedStorage.setVisibleWithoutReadAccess(
                this.getConfigManager().getSetting(Settings.STORAGE_FILTER) == StorageFilter.NONE
                        && (this.connectedStorage instanceof ExternalItemStorage
                                || this.connectedStorage instanceof ExternalFluidStorage));

        boolean extractFilterActive = currentAccess == AccessRestriction.READ;
        final ExtractionMode currentExtractionMode = (ExtractionMode) this.getConfigManager()
                .getSetting(Settings.EXTRACTION_MODE);
        if (currentExtractionMode == ExtractionMode.STRICT) {
            extractFilterActive |= currentAccess == AccessRestriction.READ_WRITE;
        }
        this.mountedStorage.setExtractFilter(extractFilterActive ? partitionFilter : DefaultPriorityList.INSTANCE);
        this.mountedStorage.setFilterAvailableContents(extractFilterActive);
    }

    private String getDebugSource() {
        final TileEntity self = this.getHost() == null ? null : this.getHost().getTile();
        final ForgeDirection side = this.getSide();
        if (self == null || self.getWorldObj() == null) {
            return "StorageBus[unknown]";
        }

        final TileEntity target = this.getAdjacentTile();
        final String targetName = target == null ? "null" : target.getClass().getName();
        return String.format(
                "StorageBus[dim=%d x=%d y=%d z=%d side=%s target=%s]",
                self.getWorldObj().provider.dimensionId,
                self.xCoord,
                self.yCoord,
                self.zCoord,
                side,
                targetName);
    }

    private boolean hasConnectedStorage() {
        return this.connectedStorage != NullMEStorage.INSTANCE;
    }

    private boolean isSticky() {
        return this.getInstalledUpgrades(Upgrades.STICKY) > 0;
    }

    private static final class KeyTypeFilter implements KeyFilter {

        private final AEKeyType keyType;

        private KeyTypeFilter(AEKeyType keyType) {
            this.keyType = keyType;
        }

        @Override
        public boolean matches(AEKey input) {
            return input != null && input.getType() == keyType;
        }

        @Override
        public boolean isEmpty() {
            return false;
        }

        @Override
        public Iterable<AEKey> getKeys() {
            return Collections.emptyList();
        }

        @Override
        public boolean equals(Object obj) {
            return obj instanceof KeyTypeFilter other && this.keyType == other.keyType;
        }

        @Override
        public int hashCode() {
            return this.keyType.hashCode();
        }
    }

    private static final class ConnectedStorage {

        private final AmountIndexedStorage storage;
        private final @Nullable NetworkStorage linkedNetwork;

        private static ConnectedStorage local(ObservableStorage storage) {
            return new ConnectedStorage(storage, null);
        }

        private static ConnectedStorage linked(AmountIndexedStorage storage, NetworkStorage linkedNetwork) {
            return new ConnectedStorage(storage, linkedNetwork);
        }

        private ConnectedStorage(AmountIndexedStorage storage, @Nullable NetworkStorage linkedNetwork) {
            this.storage = storage;
            this.linkedNetwork = linkedNetwork;
        }
    }

    private IPartitionList createPartitionList() {
        if (!this.oreFilterString.isEmpty()) {
            return new OreKeyFilter(this.oreFilterString);
        }

        final IPartitionList.Builder builder = IPartitionList.builder();
        if (this.getStackType() == ITEM_STACK_TYPE && this.getInstalledUpgrades(Upgrades.FUZZY) > 0) {
            builder.fuzzyMode((FuzzyMode) this.getConfigManager().getSetting(Settings.FUZZY_MODE));
        }

        final int slotsToUse = 18 + this.getInstalledUpgrades(Upgrades.CAPACITY) * 9;
        for (int x = 0; x < this.config.getSizeInventory() && x < slotsToUse; x++) {
            IAEStack<?> stack = this.config.getAEStackInSlot(x);

            if (this.getStackType() == FLUID_STACK_TYPE && isAE2FCLoaded
                    && stack instanceof IAEItemStack itemStack
                    && itemStack.getItem() instanceof ItemFluidPacket) {
                stack = ItemFluidPacket.getFluidAEStack(itemStack);
            }

            if (stack != null) {
                builder.add(stack.getKey());
            }
        }

        return builder.build();
    }

    private void checkInterfaceVsStorageBus(final TileEntity target, final ForgeDirection side) {
        IInterfaceHost achievement = null;

        if (target instanceof IInterfaceHost) {
            achievement = (IInterfaceHost) target;
        }

        if (target instanceof IPartHost) {
            final Object part = ((IPartHost) target).getPart(side);
            if (part instanceof IInterfaceHost) {
                achievement = (IInterfaceHost) part;
            }
        }

        if (achievement != null && achievement.getActionableNode() != null) {
            Platform.addStat(achievement.getActionableNode().getPlayerID(), Achievements.Recursive.getAchievement());
            // Platform.addStat( getActionableNode().getPlayerID(), Achievements.Recursive.getAchievement() );
        }
    }

    @Override
    public int getPriority() {
        return this.priority;
    }

    @Override
    public void setPriority(final int newValue) {
        this.priority = newValue;
        this.getHost().markForSave();
        this.resetCache(true);
        IStorageProvider.requestUpdate(this.getProxy().getNode());
    }

    @Override
    @Method(iname = IntegrationType.BuildCraftTransport)
    public ConnectOverride overridePipeConnection(final PipeType type, final ForgeDirection with) {
        return type == PipeType.ITEM && with == this.getSide() ? ConnectOverride.CONNECT : ConnectOverride.DISCONNECT;
    }

    @Override
    public String getFilter() {
        return oreFilterString;
    }

    @Override
    public void setFilter(String filter) {
        oreFilterString = filter;
        previousOreFilterString = filter;
        resetCache(true);
    }

    @Override
    public ItemStack getPrimaryGuiIcon() {
        return AEApi.instance().definitions().parts().storageBus().maybeStack(1).orNull();
    }

    @Override
    public IAEStackType<?> getStackType() {
        return ITEM_STACK_TYPE;
    }

    @Override
    public MEStorage getMountedStorage() {
        this.getConnectedStorage();
        return this.mountedStorage;
    }

    @Override
    public void saveAEStackInv() {}

    @Override
    public IAEStackInventory getAEInventoryByName(StorageName name) {
        if (name == StorageName.CONFIG) {
            return this.config;
        }
        return null;
    }
}
