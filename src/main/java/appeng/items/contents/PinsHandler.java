package appeng.items.contents;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;

import appeng.api.config.PinsRows;
import appeng.api.stacks.AEKey;
import appeng.api.storage.data.IAEStack;
import appeng.core.AELog;
import appeng.core.sync.network.NetworkHandler;
import appeng.core.sync.packets.PacketPinsUpdate;

public class PinsHandler {

    private final PinsHolder holder;
    private final PinList pinsInv;
    private PinsRows craftingPinsRows;
    private PinsRows playerPinsRows;
    private final EntityPlayer player;

    private boolean needUpdate = true;

    AEKey[] cache = new AEKey[0];

    public PinsHandler(PinsHolder holder, EntityPlayer player) {
        this.holder = holder;
        this.pinsInv = this.holder.getPinsInv(player);
        this.player = player;
        this.craftingPinsRows = this.holder.getCraftingPinsRows(player);
        this.playerPinsRows = this.holder.getPlayerPinsRows(player);
    }

    public void setPin(int idx, AEKey key) {
        if (key != null) {
            for (int i = 0; i < pinsInv.size(); i++) {
                if (key.equals(pinsInv.getPin(i))) {
                    // pinsInv.setInventorySlotContents(i, pinsInv.getStackInSlot(idx)); // swap the pin
                    pinsInv.setPin(i, pinsInv.getPin(idx));
                    break;
                }
            }
        }
        // pinsInv.setInventorySlotContents(idx, stack); // set the pin
        pinsInv.setPin(idx, key);
        needUpdate = true;
        holder.markDirty();
    }

    public AEKey getPin(int idx) {
        return pinsInv.getPin(idx);
    }

    // Adds crafted items only to the crafting pin section (indices 0 to craftingRows*9-1).
    public void addItemsToPins(Iterable<IAEStack<?>> pinsList) {
        int maxCraftingSlots = craftingPinsRows.getSlotCount();
        if (maxCraftingSlots <= 0) return;

        Iterator<IAEStack<?>> it = pinsList.iterator();

        final ArrayList<AEKey> checkCache = new ArrayList<>();
        for (int i = 0; i < maxCraftingSlots; i++) {
            AEKey key = pinsInv.getPin(i);
            if (key != null) checkCache.add(key);
        }

        AEKey itemKey = null;
        for (int i = 0; i < maxCraftingSlots; i++) {
            while (itemKey == null && it.hasNext()) {
                IAEStack<?> stack = it.next();
                AEKey key = stack == null ? null : stack.getKey();
                if (key != null && !checkCache.contains(key)) {
                    itemKey = key;
                    break;
                }
            }

            if (itemKey == null) break;
            if (pinsInv.getPin(i) != null) continue;
            pinsInv.setPin(i, itemKey);
            checkCache.add(itemKey);
            itemKey = null;
        }
        needUpdate = true;
        holder.markDirty();
    }

    public void setPinsRows(PinsRows craftingRows, PinsRows playerRows) {
        if (craftingPinsRows == craftingRows && playerPinsRows == playerRows) return;
        craftingPinsRows = craftingRows;
        playerPinsRows = playerRows;
        holder.setPinsRows(player, craftingRows, playerRows);
        update(true);
    }

    public PinsRows getCraftingPinsRows() {
        return craftingPinsRows;
    }

    public PinsRows getPlayerPinsRows() {
        return playerPinsRows;
    }

    /** Returns the full pins array (TOTAL_SLOTS) for the client. */
    public AEKey[] getEnabledPins() {
        if (needUpdate) update();
        return cache;
    }

    public EntityPlayer getPlayer() {
        return player;
    }

    public void update() {
        update(false);
    }

    public void update(boolean forceSendPacket) {
        needUpdate = false;
        final AEKey[] newPins = new AEKey[PinList.TOTAL_SLOTS];
        for (int i = 0; i < PinList.TOTAL_SLOTS; i++) {
            newPins[i] = pinsInv.getPin(i);
        }

        if (!forceSendPacket && Arrays.equals(cache, newPins)) return;
        cache = newPins;

        if (player instanceof EntityPlayerMP mp) {
            try {
                NetworkHandler.instance.sendTo(new PacketPinsUpdate(newPins, craftingPinsRows, playerPinsRows), mp);
            } catch (IOException e) {
                AELog.debug(e);
            }
        }
    }
}
