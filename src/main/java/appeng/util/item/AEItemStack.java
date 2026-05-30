/*
 * This file is part of Applied Energistics 2. Copyright (c) 2013 - 2014, AlgorithmX2, All rights reserved. Applied
 * Energistics 2 is free software: you can redistribute it and/or modify it under the terms of the GNU Lesser General
 * Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any
 * later version. Applied Energistics 2 is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY;
 * without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU Lesser General
 * Public License for more details. You should have received a copy of the GNU Lesser General Public License along with
 * Applied Energistics 2. If not, see <http://www.gnu.org/licenses/lgpl>.
 */

package appeng.util.item;

import static appeng.util.item.AEItemStackType.ITEM_STACK_TYPE;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.security.InvalidParameterException;
import java.util.List;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

import net.minecraft.client.Minecraft;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.IChatComponent;
import net.minecraft.util.StatCollector;
import net.minecraft.world.World;

import appeng.api.config.FuzzyMode;
import appeng.api.stacks.AEItemKey;
import appeng.api.storage.StorageChannel;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.storage.data.IAEStackType;
import appeng.api.storage.data.IAETagCompound;
import appeng.client.api.AEKeyRendering;
import appeng.util.Platform;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import io.netty.buffer.ByteBuf;

public final class AEItemStack extends AEStack<IAEItemStack> implements IAEItemStack, Comparable<AEItemStack> {

    /** Identity key; writable only in this class and {@link FuzzySearch} (subSet sentinels). */
    AEItemKey key;
    /** Matches ItemStack damage-for-display; writable only in this class and {@link FuzzySearch} (subSet sentinels). */
    int displayDamage;
    private String displayName;

    @SideOnly(Side.CLIENT)
    private List<String> tooltip;

    AEItemStack(final AEItemStack is) {
        this.key = is.key;
        this.displayDamage = is.displayDamage;
        this.setStackSize(is.getStackSize());
        this.setCraftable(is.isCraftable());
        this.setCountRequestable(is.getCountRequestable());
        this.setCountRequestableCrafts(is.getCountRequestableCrafts());
        this.setUsedPercent(is.getUsedPercent());
    }

    private AEItemStack(final ItemStack is) {
        if (is == null) {
            throw new InvalidParameterException("null is not a valid ItemStack for AEItemStack.");
        }

        final Item item = is.getItem();
        if (item == null) {
            throw new InvalidParameterException("Contained item is null, thus not a valid ItemStack for AEItemStack.");
        }

        this.key = AEItemKey.of(is);
        this.displayDamage = is.getItemDamageForDisplay();

        this.setStackSize(is.stackSize);
        this.setCraftable(false);
        this.setCountRequestable(0);
        this.setCountRequestableCrafts(0);
        this.setUsedPercent(0);
    }

    public static IAEItemStack loadItemStackFromNBT(final NBTTagCompound i) {
        if (i == null) {
            return null;
        }

        final ItemStack itemstack = ItemStack.loadItemStackFromNBT(i);
        if (itemstack == null) {
            return null;
        }

        final AEItemStack item = AEItemStack.create(itemstack);
        // item.priority = i.getInteger( "Priority" );
        item.setStackSize(i.getLong("Cnt"));
        item.setCountRequestable(i.getLong("Req"));
        item.setCraftable(i.getBoolean("Craft"));
        item.setCountRequestableCrafts(i.getLong("ReqMade"));
        item.setUsedPercent(i.getFloat("UsedPercent"));
        return item;
    }

    @Nullable
    public static AEItemStack create(final ItemStack stack) {
        if (stack == null) {
            return null;
        }

        return new AEItemStack(stack);
    }

    public static IAEItemStack loadItemStackFromPacket(final ByteBuf data) throws IOException {
        final byte mask = data.readByte();
        // byte PriorityType = (byte) (mask & 0x03);
        final byte stackType = (byte) ((mask & 0x0C) >> 2);
        final byte countReqType = (byte) ((mask & 0x30) >> 4);
        final boolean isCraftable = (mask & 0x40) > 0;
        final boolean hasTagCompound = (mask & 0x80) > 0;

        // don't send this...
        final NBTTagCompound d = new NBTTagCompound();

        d.setShort("id", data.readShort());
        d.setShort("Damage", data.readShort());
        d.setByte("Count", (byte) 0);

        if (hasTagCompound) {
            final int len = data.readInt();

            final byte[] bd = new byte[len];
            data.readBytes(bd);

            final ByteArrayInputStream di = new ByteArrayInputStream(bd);
            d.setTag("tag", CompressedStreamTools.read(new DataInputStream(di)));
        }

        // long priority = getPacketValue( PriorityType, data );
        final long stackSize = getPacketValue(stackType, data);
        final long countRequestable = getPacketValue(countReqType, data);

        final byte mask2 = data.readByte();
        final byte countReqMadeType = (byte) ((mask2 & 0x3));
        final byte usedPercentType = (byte) ((mask2 & 0xC) >> 2);
        final long countRequestableCrafts = getPacketValue(countReqMadeType, data);
        final long longUsedPercent = getPacketValue(usedPercentType, data);

        final ItemStack itemstack = ItemStack.loadItemStackFromNBT(d);
        if (itemstack == null) {
            return null;
        }

        final AEItemStack item = AEItemStack.create(itemstack);
        // item.priority = (int) priority;
        item.setStackSize(stackSize);
        item.setCountRequestable(countRequestable);
        item.setCraftable(isCraftable);
        item.setCountRequestableCrafts(countRequestableCrafts);
        item.setUsedPercent(longUsedPercent / 10000f);
        return item;
    }

    @Override
    public void add(final IAEItemStack option) {
        if (option == null) {
            return;
        }

        // if ( priority < ((AEItemStack) option).priority )
        // priority = ((AEItemStack) option).priority;

        this.incStackSize(option.getStackSize());
        this.setCountRequestable(this.getCountRequestable() + option.getCountRequestable());
        this.setCraftable(this.isCraftable() || option.isCraftable());
        this.setCountRequestableCrafts(this.getCountRequestableCrafts() + option.getCountRequestableCrafts());
        this.setUsedPercent(this.getUsedPercent() + option.getUsedPercent());
    }

    @Override
    public void writeToNBT(final NBTTagCompound i) {
        /*
         * Mojang Fucked this over ; GC Optimization - Ugly Yes, but it saves a lot in the memory department.
         */

        /*
         * NBTBase id = i.getTag( "id" ); NBTBase Count = i.getTag( "Count" ); NBTBase Cnt = i.getTag( "Cnt" ); NBTBase
         * Req = i.getTag( "Req" ); NBTBase Craft = i.getTag( "Craft" ); NBTBase Damage = i.getTag( "Damage" );
         */

        /*
         * if ( id != null && id instanceof NBTTagShort ) ((NBTTagShort) id).data = (short) this.def.item.itemID; else
         */
        i.setShort("id", (short) Item.itemRegistry.getIDForObject(this.getItem()));

        /*
         * if ( Count != null && Count instanceof NBTTagByte ) ((NBTTagByte) Count).data = (byte) 0; else
         */
        i.setByte("Count", (byte) 0);

        /*
         * if ( Cnt != null && Cnt instanceof NBTTagLong ) ((NBTTagLong) Cnt).data = this.stackSize; else
         */
        i.setLong("Cnt", this.getStackSize());

        /*
         * if ( Req != null && Req instanceof NBTTagLong ) ((NBTTagLong) Req).data = this.stackSize; else
         */
        i.setLong("Req", this.getCountRequestable());

        /*
         * if ( Craft != null && Craft instanceof NBTTagByte ) ((NBTTagByte) Craft).data = (byte) (this.isCraftable() ?
         * 1 : 0); else
         */
        i.setBoolean("Craft", this.isCraftable());

        /*
         * if ( Damage != null && Damage instanceof NBTTagShort ) ((NBTTagShort) Damage).data = (short)
         * this.def.damageValue; else
         */
        i.setShort("Damage", (short) this.getItemDamage());

        if (this.getTagCompound() != null) {
            i.setTag("tag", (NBTTagCompound) this.getTagCompound());
        } else {
            i.removeTag("tag");
        }

        // Don't break any existing drive swapping automation in the world
        if (this.getCountRequestableCrafts() != 0L) i.setLong("ReqMade", this.getCountRequestableCrafts());

        if (this.getUsedPercent() != 0) i.setFloat("UsedPercent", this.getUsedPercent());
    }

    @Override
    public boolean fuzzyComparison(final Object st, final FuzzyMode mode) {
        if (st instanceof AEItemStack other) {
            return this.sameOre(other) || fuzzyComparison(other.key, mode);
        }

        if (st instanceof ItemStack) {
            final ItemStack o = (ItemStack) st;

            if (OreHelper.INSTANCE.sameOre(this, o)) {
                return true;
            }

            if (o.getItem() == this.getItem()) {
                if (this.getItem().isDamageable()) {
                    final ItemStack a = this.key.getReadonlyStack();

                    try {
                        if (mode == FuzzyMode.IGNORE_ALL) {
                            return true;
                        } else if (mode == FuzzyMode.PERCENT_99) {
                            return (a.getItemDamageForDisplay() > 1) == (o.getItemDamageForDisplay() > 1);
                        } else {
                            final float percentDamageOfA = 1.0f
                                    - (float) a.getItemDamageForDisplay() / (float) a.getMaxDamage();
                            final float percentDamageOfB = 1.0f
                                    - (float) o.getItemDamageForDisplay() / (float) o.getMaxDamage();

                            return (percentDamageOfA > mode.breakPoint) == (percentDamageOfB > mode.breakPoint);
                        }
                    } catch (final Throwable e) {
                        if (mode == FuzzyMode.IGNORE_ALL) {
                            return true;
                        } else if (mode == FuzzyMode.PERCENT_99) {
                            return (a.getItemDamage() > 1) == (o.getItemDamage() > 1);
                        } else {
                            final float percentDamageOfA = (float) a.getItemDamage() / (float) a.getMaxDamage();
                            final float percentDamageOfB = (float) o.getItemDamage() / (float) o.getMaxDamage();

                            return (percentDamageOfA > mode.breakPoint) == (percentDamageOfB > mode.breakPoint);
                        }
                    }
                }

                return this.getItemDamage() == o.getItemDamage();
            }
        }

        return false;
    }

    private boolean fuzzyComparison(final AEItemKey otherKey, final FuzzyMode mode) {
        if (this.getItem() != otherKey.getItem()) {
            return false;
        }

        if (!this.getItem().isDamageable()) {
            return this.getItemDamage() == otherKey.getItemDamage();
        }

        return this.key.fuzzyEquals(otherKey, mode);
    }

    @Override
    public IAEItemStack copy() {
        return new AEItemStack(this);
    }

    @Override
    public IAEItemStack empty() {
        final IAEItemStack dup = this.copy();
        dup.reset();
        return dup;
    }

    @Override
    public IAETagCompound getTagCompound() {
        return (IAETagCompound) this.key.getInternalTag();
    }

    @Override
    public boolean isItem() {
        return true;
    }

    @Override
    public boolean isFluid() {
        return false;
    }

    @Override
    public StorageChannel getChannel() {
        return StorageChannel.ITEMS;
    }

    @Override
    public String getLocalizedName() {
        String name = this.displayName;
        if (name == null) {
            name = StatCollector.translateToLocal(this.getItem().getUnlocalizedName() + ".name");
        }
        return name;
    }

    @Override
    public ItemStack getItemStack() {
        return this.key.toStack(this.getStackSize());
    }

    @Override
    public Item getItem() {
        return this.key.getItem();
    }

    @Override
    public int getItemDamage() {
        return this.key.getItemDamage();
    }

    @Override
    public boolean sameOre(final IAEItemStack is) {
        return OreHelper.INSTANCE.sameOre(this, is);
    }

    @Override
    public boolean isSameType(final IAEItemStack otherStack) {
        if (otherStack == null) {
            return false;
        }

        return this.key.equals(((AEItemStack) otherStack).key);
    }

    @Override
    public boolean isSameType(final Object otherStack) {
        if (otherStack instanceof AEItemStack ais) return isSameType(ais);
        else if (otherStack instanceof ItemStack is) return isSameType(is);

        return false;
    }

    @Override
    public boolean isSameType(final ItemStack otherStack) {
        if (otherStack == null) {
            return false;
        }

        return this.key.matches(otherStack);
    }

    @Override
    public int hashCode() {
        return this.key.hashCode();
    }

    @Override
    public boolean equals(final Object ia) {
        if (ia instanceof AEItemStack ais) {
            return ais.key.equals(this.key);
        } else if (ia instanceof ItemStack is) {
            return this.key.matches(is);
        }
        return false;
    }

    @Override
    public String toString() {
        return this.getItemStack().toString();
    }

    @Override
    public int compareTo(final AEItemStack b) {
        final int id = Item.getIdFromItem(this.getItem()) - Item.getIdFromItem(b.getItem());
        if (id != 0) {
            return id;
        }

        final int damageValue = this.getItemDamage() - b.getItemDamage();
        if (damageValue != 0) {
            return damageValue;
        }

        final int displayDamage = this.displayDamage - b.displayDamage;
        if (displayDamage != 0) {
            return displayDamage;
        }

        return (this.getTagCompound() == b.getTagCompound()) ? 0 : this.compareNBT(b);
    }

    private int compareNBT(final AEItemStack b) {
        final int nbt = this.compare(
                (this.getTagCompound() instanceof AESharedNBT tag ? tag.getHash() : 0),
                (b.getTagCompound() instanceof AESharedNBT tag ? tag.getHash() : 0));
        if (nbt == 0) {
            return this.compare(
                    System.identityHashCode(this.getTagCompound()),
                    System.identityHashCode(b.getTagCompound()));
        }
        return nbt;
    }

    private int compare(final int l, final int m) {
        return Integer.compare(l, m);
    }

    @SideOnly(Side.CLIENT)
    public List<String> getToolTip() {
        if (this.tooltip != null) {
            return this.tooltip;
        }

        this.tooltip = Platform.getTooltip(this.getItemStack());
        return this.tooltip;
    }

    @Override
    public String getDisplayName() {
        if (this.displayName == null) {
            this.displayName = this.key.getDisplayName();
        }

        return this.displayName;
    }

    @Override
    public String getUnlocalizedName() {
        return getItem().getUnlocalizedName();
    }

    @Override
    public IChatComponent getChatComponent() {
        return this.key.getDisplayComponent();
    }

    // addon...
    public String getModID() {
        return this.getModId();
    }

    @Override
    public String getModId() {
        return this.key.getModId();
    }

    public boolean isOre() {
        return this.getOreReference() != null;
    }

    @Override
    protected void writeIdentity(final ByteBuf i) throws IOException {
        i.writeShort(Item.itemRegistry.getIDForObject(this.getItem()));
        i.writeShort(this.getItemDamage());
    }

    @Override
    protected void readNBT(final ByteBuf i) throws IOException {
        if (this.hasTagCompound()) {
            final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            final DataOutputStream data = new DataOutputStream(bytes);

            CompressedStreamTools.write((NBTTagCompound) this.getTagCompound(), data);

            final byte[] tagBytes = bytes.toByteArray();
            final int size = tagBytes.length;

            i.writeInt(size);
            i.writeBytes(tagBytes);
        }
    }

    @Override
    public boolean hasTagCompound() {
        return this.getTagCompound() != null;
    }

    @Override
    @Nonnull
    public AEItemKey getKey() {
        return this.key;
    }

    OreReference getOreReference() {
        return OreHelper.INSTANCE.getReference(this.key);
    }

    @Override
    public void setTagCompound(NBTTagCompound tagCompound) {
        if (tagCompound != null) {
            this.key = AEItemKey.ofInternal(this.getItem(), this.getItemDamage(), tagCompound);
        }
    }

    @Override
    public ItemStack getItemStackForNEI() {
        return this.getItemStack();
    }

    @Override
    @SideOnly(Side.CLIENT)
    public void drawInGui(Minecraft mc, int x, int y) {
        AEKeyRendering.drawInGui(mc, x, y, this.key);
    }

    @Override
    public void drawOnBlockFace(World world) {
        AEKeyRendering.drawOnBlockFace(world, this.key);
    }

    @Override
    public int getAmountPerUnit() {
        return 1;
    }

    @Override
    public IAEStackType<IAEItemStack> getStackType() {
        return ITEM_STACK_TYPE;
    }
}
