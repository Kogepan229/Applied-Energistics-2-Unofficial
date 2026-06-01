/*
 * The MIT License (MIT) Copyright (c) 2013 AlgorithmX2 Permission is hereby granted, free of charge, to any person
 * obtaining a copy of this software and associated documentation files (the "Software"), to deal in the Software
 * without restriction, including without limitation the rights to use, copy, modify, merge, publish, distribute,
 * sublicense, and/or sell copies of the Software, and to permit persons to whom the Software is furnished to do so,
 * subject to the following conditions: The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software. THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND,
 * EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE
 * AND NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE
 * SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
 */

package appeng.api.networking.storage;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import appeng.api.networking.IGridCache;
import appeng.api.networking.IGridNode;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.IStorageProvider;
import appeng.api.storage.MEStorage;

/**
 * Common base class for item / fluid storage caches.
 */
@NullMarked
public interface IStorageGrid extends IGridCache {

    MEStorage getInventory();

    KeyCounter getCachedInventory();

    /**
     * Invalidates the cached inventory, causing it to be rebuilt on the next access or watcher tick.
     * <p>
     * This is a performance-intensive operation and should be used with care.
     */
    void invalidateCache();

    void setCraftingOutputStorage(@Nullable MEStorage storage);

    void addCraftingOutputStorage(MEStorage storage);

    void removeCraftingOutputStorage(MEStorage storage);

    void addGlobalStorageProvider(IStorageProvider provider);

    void removeGlobalStorageProvider(IStorageProvider provider);

    void refreshNodeStorageProvider(IGridNode node);

    void refreshGlobalStorageProvider(IStorageProvider provider);

}
