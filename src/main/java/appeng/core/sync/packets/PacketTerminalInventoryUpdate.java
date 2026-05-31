package appeng.core.sync.packets;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import javax.annotation.Nullable;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.entity.player.EntityPlayer;

import appeng.api.stacks.AEKey;
import appeng.api.storage.data.TerminalInventoryEntry;
import appeng.client.gui.implementations.GuiMEMonitorable;
import appeng.core.AELog;
import appeng.core.sync.AppEngPacket;
import appeng.core.sync.network.INetworkInfo;
import cpw.mods.fml.common.network.internal.FMLProxyPacket;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;

public class PacketTerminalInventoryUpdate extends AppEngPacket {

    private final int containerId;
    private final boolean fullUpdate;
    private final List<TerminalInventoryEntry> entries;

    @Nullable
    private final ByteBuf data;

    public PacketTerminalInventoryUpdate(final ByteBuf stream) throws IOException {
        this.data = null;
        this.containerId = stream.readInt();
        this.fullUpdate = stream.readBoolean();

        int count = stream.readInt();
        this.entries = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            long serial = stream.readLong();
            AEKey what = AEKey.readKey(stream);
            long storedAmount = stream.readLong();
            boolean craftable = stream.readBoolean();
            this.entries.add(new TerminalInventoryEntry(serial, what, storedAmount, craftable));
        }
    }

    public PacketTerminalInventoryUpdate(int containerId, boolean fullUpdate, List<TerminalInventoryEntry> entries)
            throws IOException {
        this.containerId = containerId;
        this.fullUpdate = fullUpdate;
        this.entries = Collections.unmodifiableList(new ArrayList<>(entries));

        ByteBuf output = Unpooled.buffer();
        output.writeInt(this.getPacketID());
        output.writeInt(containerId);
        output.writeBoolean(fullUpdate);
        output.writeInt(entries.size());
        for (TerminalInventoryEntry entry : entries) {
            output.writeLong(entry.serial());
            AEKey.writeKey(output, entry.what());
            output.writeLong(entry.storedAmount());
            output.writeBoolean(entry.craftable());
        }
        this.data = output;
    }

    @Override
    @SideOnly(Side.CLIENT)
    public void clientPacketData(final INetworkInfo network, final AppEngPacket packet, final EntityPlayer player) {
        if (player.openContainer == null || player.openContainer.windowId != this.containerId) {
            return;
        }

        final GuiScreen gs = Minecraft.getMinecraft().currentScreen;
        if (gs instanceof GuiMEMonitorable gui) {
            gui.postTerminalUpdate(this.fullUpdate, this.entries);
        }
    }

    @Nullable
    @Override
    public FMLProxyPacket getProxy() {
        try {
            this.configureWrite(this.data);
            return super.getProxy();
        } catch (final RuntimeException e) {
            AELog.debug(e);
            return null;
        }
    }
}
