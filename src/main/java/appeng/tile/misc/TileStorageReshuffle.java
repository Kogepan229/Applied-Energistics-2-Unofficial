package appeng.tile.misc;

import java.util.Iterator;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraftforge.common.util.Constants.NBT;

import org.jetbrains.annotations.NotNull;

import appeng.api.config.Actionable;
import appeng.api.config.HealthSortOrder;
import appeng.api.config.Settings;
import appeng.api.config.SortDir;
import appeng.api.config.YesNo;
import appeng.api.implementations.ITypeFilterProvider;
import appeng.api.networking.GridFlags;
import appeng.api.networking.IGrid;
import appeng.api.networking.events.MENetworkChannelsChanged;
import appeng.api.networking.events.MENetworkEventSubscribe;
import appeng.api.networking.events.MENetworkPowerStatusChange;
import appeng.api.networking.security.ReshuffleActionSource;
import appeng.api.stacks.AEKey;
import appeng.api.storage.data.IAEStack;
import appeng.api.storage.data.IItemList;
import appeng.api.util.IConfigManager;
import appeng.api.util.IConfigurableObject;
import appeng.helpers.ReshuffleReport;
import appeng.helpers.ReshuffleTask;
import appeng.helpers.ScanTask;
import appeng.me.GridAccessException;
import appeng.me.cache.GridStorageCache;
import appeng.tile.TileEvent;
import appeng.tile.events.TileEventType;
import appeng.tile.grid.AENetworkTile;
import appeng.util.AEStackTypeFilter;
import appeng.util.ConfigManager;
import appeng.util.IConfigManagerHost;
import appeng.util.Platform;
import appeng.util.item.IAEStackList;
import io.netty.buffer.ByteBuf;

public class TileStorageReshuffle extends AENetworkTile
        implements IConfigurableObject, IConfigManagerHost, ITypeFilterProvider {

    private ReshuffleTask activeTask = null;
    private AEStackTypeFilter lockedTypeFilters = null;

    private final AEStackTypeFilter typeFilters = new AEStackTypeFilter();
    private final ConfigManager cm = new ConfigManager(this);

    private ReshuffleReport reshuffleReport = null;
    private ScanTask lastScan = null;

    private IItemList<IAEStack<?>> cantInject = new IAEStackList();

    public TileStorageReshuffle() {
        this.getProxy().setFlags(GridFlags.REQUIRE_CHANNEL);
        this.getProxy().setIdlePowerUsage(4.0);

        this.cm.registerSetting(Settings.INCLUDE_SUBNETS, YesNo.YES);
        this.cm.registerSetting(Settings.INSERT_ORDER, YesNo.YES);
        this.cm.registerSetting(Settings.CELL_HEALTH_SORT, HealthSortOrder.FILL_PCT);
        this.cm.registerSetting(Settings.SORT_DIRECTION, SortDir.ASCENDING);
    }

    @MENetworkEventSubscribe
    public void stateChange(final MENetworkChannelsChanged c) {
        final boolean current = this.getProxy().isActive();
        if (this.isActive != current) {
            this.isActive = current;
            this.markForUpdate();
        }
    }

    private boolean isActive = false;

    @MENetworkEventSubscribe
    public void stateChange(final MENetworkPowerStatusChange c) {
        final boolean current = this.getProxy().isActive();
        if (this.isActive != current) {
            this.isActive = current;
            this.markForUpdate();
            if (!current && this.activeTask != null) this.cancelReshuffle();
        }
    }

    @TileEvent(TileEventType.NETWORK_WRITE)
    public void writeToStream_TileStorageReshuffle(final ByteBuf data) {
        data.writeBoolean(this.activeTask != null && this.activeTask.isRunning());
    }

    private boolean wasRunning = false;

    @TileEvent(TileEventType.NETWORK_READ)
    public boolean readFromStream_TileStorageReshuffle(final ByteBuf data) {
        final boolean wasRunning = this.wasRunning;
        this.wasRunning = data.readBoolean();
        return wasRunning != this.wasRunning;
    }

    @TileEvent(TileEventType.WORLD_NBT_WRITE)
    public void writeToNBT_TileStorageReshuffle(final NBTTagCompound data) {
        this.cm.writeToNBT(data);
        this.typeFilters.writeToNBT(data);
        if (this.activeTask != null && this.activeTask.isRunning()) this.activeTask.nbt(data);
        data.setTag("cantInject", Platform.writeAEStackListNBT(this.cantInject));
    }

    @TileEvent(TileEventType.WORLD_NBT_READ)
    public void readFromNBT_TileStorageReshuffle(final NBTTagCompound data) {
        this.cm.readFromNBT(data);
        this.typeFilters.readFromNBT(data);
        this.cantInject = Platform.readAEStackListNBT(data.getTagList("cantInject", NBT.TAG_COMPOUND));
        ReshuffleTask.nbtLoad(data, this.cantInject);
    }

    int count = 0;

    @TileEvent(TileEventType.TICK)
    public void Tick_TileStorageReshuffle() {
        try {
            if (this.activeTask != null) {
                if (this.activeTask.isRunning()) {
                    this.activeTask.processNextBatch();
                    this.reshuffleReport = this.activeTask.getReport();
                } else {
                    unlockStorage();
                    this.reshuffleReport = this.activeTask.getReport();
                    this.activeTask = null;
                }

                this.markDirty();
                this.markForUpdate();
            } else {
                if (!this.cantInject.isEmpty() && this.count >= 240) {
                    this.count = 0;
                    this.returnPendingItems();
                } else this.count++;
            }
        } catch (final Exception ignored) {
            this.activeTask.error();
            this.reshuffleReport = this.activeTask.getReport();
            this.activeTask = null;
            this.unlockStorage();
        }
    }

    @Override
    @NotNull
    public AEStackTypeFilter getTypeFilters() {
        return this.typeFilters;
    }

    public YesNo getIncludeSubnets() {
        return (YesNo) this.cm.getSetting(Settings.INCLUDE_SUBNETS);
    }

    public YesNo getInsertOrder() {
        return (YesNo) this.cm.getSetting(Settings.INSERT_ORDER);
    }

    public HealthSortOrder getCellHealthSort() {
        return (HealthSortOrder) this.cm.getSetting(Settings.CELL_HEALTH_SORT);
    }

    public SortDir getCellHeathSortDir() {
        return (SortDir) this.cm.getSetting(Settings.SORT_DIRECTION);
    }

    @Override
    public void onChangeTypeFilters() {
        this.saveChanges();
    }

    public void startReshuffle() {
        if (!this.getProxy().isActive()) return;
        if (this.activeTask != null) return;

        try {
            if (!(this.getProxy().getStorage() instanceof GridStorageCache storageGrid)) return;

            final boolean includeSubnets = this.cm.getSetting(Settings.INCLUDE_SUBNETS) == YesNo.YES;
            final boolean insertOrder = this.cm.getSetting(Settings.INSERT_ORDER) == YesNo.YES;
            this.lockedTypeFilters = new AEStackTypeFilter(this.typeFilters);
            storageGrid.setReshuffleLocked(this.lockedTypeFilters, true);

            this.activeTask = new ReshuffleTask(
                    new AEStackTypeFilter(this.typeFilters),
                    storageGrid,
                    this.cantInject,
                    new ReshuffleActionSource(this),
                    includeSubnets,
                    insertOrder);

            this.activeTask.initialize();
            this.markForUpdate();

        } catch (GridAccessException ignored) {}
    }

    public void cancelReshuffle() {
        if (this.activeTask != null) {
            this.activeTask.cancel();
            unlockStorage();
            this.reshuffleReport = this.activeTask.getReport();
            this.activeTask = null;
            this.markDirty();
            this.markForUpdate();
        }
    }

    public void scanNetwork() {
        if (!this.getProxy().isActive()) {
            this.lastScan = null;
            this.markDirty();
            return;
        }
        try {
            final IGrid grid = this.getProxy().getGrid();
            this.lastScan = new ScanTask();
            this.lastScan.scanGrid(grid);
            this.markDirty();
        } catch (GridAccessException e) {
            this.lastScan = null;
            this.markDirty();
        }
    }

    private void returnPendingItems() {
        try {
            final Iterator<IAEStack<?>> i = this.cantInject.iterator();
            while (i.hasNext()) {
                final IAEStack<?> aes = i.next();
                final AEKey key = aes.getKey();

                final long inserted = this.getProxy().getStorage().getInventory()
                        .insert(key, aes.getStackSize(), Actionable.MODULATE, new ReshuffleActionSource(this));
                if (inserted < aes.getStackSize()) {
                    final IAEStack<?> remainder = aes.copy();
                    remainder.setStackSize(aes.getStackSize() - inserted);
                    this.cantInject.add(remainder);
                }

                i.remove();
            }
        } catch (Exception ignored) {}
    }

    public ScanTask getScan() {
        return this.lastScan;
    }

    private void unlockStorage() {
        if (this.lockedTypeFilters != null) {
            try {
                if (this.getProxy().getStorage() instanceof GridStorageCache storageGrid) {
                    storageGrid.setReshuffleLocked(this.lockedTypeFilters, false);
                }
            } catch (GridAccessException ignored) {} finally {
                this.lockedTypeFilters = null;
            }
        }
    }

    @Override
    public IConfigManager getConfigManager() {
        return this.cm;
    }

    @Override
    public void updateSetting(final IConfigManager manager, final Enum settingName, final Enum newValue) {
        this.saveChanges();
    }

    public boolean isReshuffleRunning() {
        if (Platform.isServer()) return this.activeTask != null && this.activeTask.isRunning();
        return this.wasRunning;
    }

    public ReshuffleReport getReshuffleReport() {
        return this.reshuffleReport;
    }
}
