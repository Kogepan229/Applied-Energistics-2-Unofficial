# パフォーマンス優先のMEストレージ再設計案

## 背景

この文書は、spark profile `https://spark.lucko.me/aLQETcowyM` と master 側 profile
`profile-2026-05-31_18.35.56.sparkprofile` を見たうえで、AE2 の storage / notification を
パフォーマンス優先で作り直すならどう設計するかをまとめたもの。

ae2nh profile では、AE2 側の主要な負荷は次の経路に集中していた。

```text
appeng.hooks.TickHandler.onTick
  appeng.me.Grid.update
    appeng.me.cache.GridStorageCache.onUpdateTick
      appeng.api.storage.StorageMonitor.onTick
        appeng.api.storage.StorageMonitor.updateCachedStacks
          appeng.me.storage.NetworkStorage.getAvailableStacks
            appeng.me.storage.NetworkStorage.buildAvailableStacksTree
            appeng.me.storage.NetworkKeyCounter.buildFinalList
```

`StorageMonitor.updateCachedStacks` の子時間の大半は `NetworkStorage.getAvailableStacks` と
`StorageBusStorage.getAvailableStacksTree` で、watcher が存在する network の全ストレージ内容を
tick ごとに作り直すことが支配的なコストになっていた。

このため、最重要の設計方針は次である。

- watcher や terminal のために、tick ごとに network 全体を列挙しない。
- storage mutation のたびに、watcher / listener へ同期的に深い通知や list rebuild を流さない。
- 変更は軽量な dirty / delta として記録し、通知と表示用 index 更新は server end で tick ごとにまとめて行う。
- Storage Bus 経由の subnet 走査は、hot path で再帰的な全量集計をしない。

## 最新 profile `ETyLN0jOCf` で見えた次の課題

`https://spark.lucko.me/ETyLN0jOCf` は、上記の旧 `updateCachedStacks` 支配 profile とは形が変わっている。
30.279 秒 sample で AE2 の主要経路は次だった。

```text
appeng.hooks.TickHandler.onTick
  appeng.me.Grid.update
    appeng.me.cache.CraftingGridCache.onUpdateTick
      appeng.me.cluster.implementations.CraftingCPUCluster.executeCrafting
    appeng.me.cache.GridStorageCache.onUpdateTick
      appeng.api.storage.StorageMonitor.onTick
        appeng.api.storage.StorageMonitor.flushPendingChanges
          appeng.api.storage.StorageMonitor.flushDirtyKeys
            appeng.me.storage.NetworkStorage.getStoredAmount
            appeng.me.storage.NetworkStorage.canResolveDirtyKey
    appeng.me.cache.TickManagerCache.onUpdateTick
      com.glodblock.github.common.tile.TileLevelMaintainer.tickingRequest
```

`StorageMonitor.updateCachedStacks` は 4 ms 程度で、旧 profile のような毎 tick full rebuild は主因ではない。
一方で `StorageMonitor.flushDirtyKeys` が 384 ms、`NetworkStorage.getStoredAmount` 合計が 544 ms、
`NetworkStorage.canResolveDirtyKey` が dirty key 解決の中で目立つ。
これは「全量 scan を避けた後、dirty key ごとに subnet / mounted storage を二度たどる」コストが
次のボトルネックになっていることを示している。

現在の `flushDirtyKeys` は、dirty key ごとにまず `canResolveDirtyKey` で全 mount / bridge を確認し、
その後 `getStoredAmount` でほぼ同じ graph を再帰的に集計する。
Storage Bus や linked network がある network では、dirty key 数と edge 数の積で負荷が伸びる。
したがって次の最適化候補は、単に full rebuild を削ることではなく、key amount resolution を
projection plan / resolver へ寄せること。

- `canResolveDirtyKey` と `getStoredAmount` を別 pass にしない。
  `resolveAmount(key, context)` が `resolved=false` または `amount` を返す形にして、同じ graph traversal を一度にする。
- `StorageAmountQueryContext` を dirty key ごとに新規作成しない。
  flush 単位の reusable context / visited marker を使い、clear ではなく epoch で再利用する。
- `priorityInventory.values()` の nested `List` traversal を hot path に残さない。
  structureDirty 時に作る mount array / bridge array を dirty key resolution でも使う。
- linked network / Storage Bus edge は、child network の committed `AmountIndex` と changed key stream から読む。
  parent が child の storage graph を毎 key 再帰確認しない。
- dirty key が watch / terminal / level emitter へ必要なだけなら、complete-list fallback へ落とさず、
  unresolved source を記録して server-end poll / structureDirty rebuild に隔離する。

Terminal でも、full rebuild ではなく incremental diff 側の次のコストが見えている。
`ContainerMEMonitorable.sendInventoryUpdates -> TerminalIndex.emitUpdate` は 216 ms で、
`TerminalIndex.queueSetChanges` から `ContainerMEMonitorable.isKeyVisible -> AEKey.toAEStack` が目立つ。
craftable diff の可視性判定で `AEKey` を毎回 legacy stack へ戻しているため、terminal の changed key 数ではなく
craftable set size に比例しやすい。
`AEKey` type / category / fuzzy metadata だけで visibility を判定できる経路を作り、
`toAEStack` は packet entry を実際に作る最後まで遅延する。

ae2fc 側では `TileLevelMaintainer.doWork` が 132 ms で、内訳は
`CraftingGridCache.getCraftables` 56 ms、`GridStorageCache.getCachedInventory` 32 ms、
`beginCraftingJob` 24 ms、`submitJob` 16 ms。
特に `doWork` 内で request ごとに
`craftingGrid.getCraftables(key -> key.equals(craftItem.getKey())).contains(craftItem.getKey())`
を呼んでいるため、craftable index の走査が繰り返される。
Level Maintainer は exact key を最大 5 件見るだけなので、次のいずれかに寄せる。

- `ICraftingGrid` に exact key craftable query を追加し、`getCraftables(predicate)` を使わない。
- 既存 API のままなら、`doWork` の先頭で craftables snapshot を一度だけ取得し、各 request は set membership にする。
- request key / quantity / batch / enable が変わっていない tick では craftability と requesting 状態を短い TTL で再利用する。
- storage amount は full `KeyCounter` ではなく、`IStorageGrid.getStoredAmount(AEKey)` で対象 key だけ読む。

ThE はこの profile では matching frame が 0 だったため、今回の優先度は低い。
ただし Essentia storage も管理下 addon として、`ObservableStorage` / `AmountIndexedStorage` / dirty-key 契約へ
同時移行する必要がある。

Crafting CPU は AE2 内で最大の AE2 負荷で、`CraftingCPUCluster.executeCrafting` が 1200 ms、
`getExpandedCondensedInputs` が 296 ms、`getExtractItems` が 220 ms。
これは storage redesign とは別軸だが、同じ profile 上では storage flush より大きい。
特に ae2fc の `FluidPatternDetails.getCondensedAEInputs`、`FluidPatternDetails.hashCode`、
`ItemFluidPacket.newAeStack` が crafting / terminal conversion 経路に出ている。
fluid pattern の condensed inputs / outputs、hash、packet stack conversion は pattern load 時に固定し、
crafting tick 中に `ItemStack` / NBT / legacy `IAEItemStack` へ戻る回数を減らす。

## master ブランチとの関係

`origin/master` の旧 `NetworkMonitor` / `GridStorageCache` は、現在の `ae2nh` の
`StorageMonitor.updateCachedStacks` よりこの方向に近い。

master 側は `postChange` によって差分を listener / watcher に流し、watcher があるだけで毎 tick
全ストレージを走査する構造ではない。この点では、profile に出ている
`StorageMonitor.updateCachedStacks` 型よりよい。

ただし、master の方式にも弱点がある。

- 変更発生時に listener / watcher へ同期通知するため、insert / extract の tail latency が通知先の処理に引きずられる。
- watcher 対象 key の full amount をその場で問い合わせるため、Storage Bus や subnet が絡むと mutation path から列挙が発生しうる。
- 短時間に同じ key が何度も変化する場合、coalesce されずに通知が増える。
- cell provider の追加・削除では、その場で cell 内容を列挙して `postChange` するため、mutation path に重い処理が入りうる。
- 通知の正しさに依存しすぎると、外部 storage や addon が通知漏れした場合に terminal / level emitter の状態が壊れる。

この案は、master の「差分駆動」に近いが、`postChange` を「即時通知」ではなく
「dirty hint / mutation log への記録」として扱う設計である。

master profile では、ae2nh profile で支配的だった
`StorageMonitor.updateCachedStacks -> NetworkStorage.getAvailableStacksTree` 型の毎 tick 全量 scan は
支配的ではなかった。一方で、master には次の負荷傾向が見える。

- `CraftingGridCache.onUpdateTick -> CraftingCPUCluster.executeCrafting` が AE2 tick の中心になる。
- `MEItemIO.store` / `NetworkMonitor.injectItems` / `NetworkInventoryHandler.injectItems` が、
  GT output bus や外部 item transfer からの高頻度挿入で目立つ。
- `NetworkMonitor.getStorageList -> NetworkInventoryHandler.getAvailableItems` は terminal や
  level maintainer の要求で発生し、`HashBasedItemList.add`、
  `CraftingGridCache.getAvailableItems`、`NetworkItemList.buildFinalItemList` に時間を使う。
- `NetworkMonitor.postChange` は即時 listener 通知、Storage Bus への再通知、
  level emitter 更新、`getAvailableItem` などに分散して時間を使う。

つまり master は、現在の `StorageMonitor.updateCachedStacks` よりは健全だが、
「mutation path で同期通知する」「必要に応じてその場で full amount / storage list を引く」
という性質は残っている。この profile は、postChange 型をそのまま最終形にするより、
mutation path は delta 記録だけにし、server end の tick 集約へ寄せる方がよい、という判断を補強している。

## 目標

### 主目標

- idle network の継続 tick cost をほぼ 0 に近づける。
- terminal / level emitter / storage monitor が存在しても、全量 scan を毎 tick しない。
- insert / extract のたびに同期 `postChange` や list rebuild が連鎖しないようにする。
- `getStorageList` / terminal query のたびに list を再構築せず、tick 内で一度作った materialized view を共有する。
- Storage Bus on Interface / subnet / 循環 network の二重計上を防ぐ。
- AE2 とすべての addon は新しい storage / notification API へ同時移行し、旧 API 互換を前提にしない。
- vanilla や対象外 mod の外部 inventory だけ fallback で扱う。
- hot path では `KeyCounter` コピー、`List<KeyAmount>` materialize、一時 collection 作成を避ける。

### 非目標

- 旧 AE2 public API を維持すること。
- vanilla や管理外 mod の inventory まで完全な event source にすること。
- tick spike を完全に避けること。
  dirty network の再構築は server end で一括実行してよい。
  重要なのは、毎 tick 常時重い処理が走ることと、insert / extract / getStorageList の各呼び出しが
  重い再構築を引き起こすことを避ける点である。

## 中核モデル

`AEKey`
: item / fluid / essentia などの stack identity。数量を持たない immutable key。

`AmountIndex`
: `AEKey -> long amount` の materialized index。terminal 表示、watcher full amount、level emitter 判定の基礎。

`StorageRevision`
: network または mounted storage の内容世代。変更があれば増える。

`DirtyKeySet`
: 変更可能性がある key の集合。正確な delta でもよいし、単なる dirty hint でもよい。

`StorageSnapshot`
: ある revision 時点の `AmountIndex` と補助 index。

`StorageBridge`
: Storage Bus など、別 network または外部 inventory を ME network に見せる edge。

`Flush`
: tick end などで dirty を集約し、index と通知を更新する処理。

mutation path では、できるだけ次だけを行う。

1. 実際の storage に insert / extract する。
2. 成功した `AEKey` と amount delta、または dirty hint を network の mutation log に記録する。
3. 対象 storage / network の revision を進める。
4. 必要な index を dirty にする。

mutation path では原則として次をしない。

- watcher host への callback
- terminal listener への packet 作成
- network 全体の `getAvailableStacks`
- Storage Bus tree の再帰的な final collapse
- 大量 cell の全内容列挙

通知と表示用 index 更新は flush に集める。

```text
insert/extract/mount/unmount/external change
  -> record delta or dirty hint
  -> bump revision
  -> enqueue network for flush

server end / demand read
  -> coalesce dirty keys
  -> update materialized indexes once for this tick
  -> notify watchers/listeners once per final amount
  -> post network storage event if anything visible changed
```

## 最終的な責務分解

現行名の `StorageMonitor` は、最終形では hot path の中心として残さない。
現在の `StorageMonitor` は storage wrapper、cached list、dirty 管理、watcher registry、watcher 通知を
同じ class に持っているが、この責務の結合が full rebuild と通知処理を同じ経路に戻しやすい。

最終形では次に分解する。

- `DirtyAccumulator`: mutation log / dirty hint / structure dirty を tick 中に coalesce する。
- `AmountIndex`: committed `AEKey -> amount` read model を保持する。
- `WatchRegistry`: key watcher / watch-all subscriber を管理する。
- `TerminalIndex`: terminal packet 用の full / dirty entry diff と serial 管理を保持する。
  terminal の検索・ソート・ページングは従来通り client `ItemRepo` が行う。
- `LevelEmitterIndex`: exact key / fuzzy / type total / all total の redstone 判定を管理する。
- flush coordinator: server end / demand flush の実行順序を管理する。

`StorageMonitor` という名前を残す場合は、移行中または外部呼び出し向けの facade / adapter に限定する。
facade が `cachedStacks`、`cacheDirty`、lazy full rebuild、watcher 通知を直接持ってはいけない。

`NetworkKeyCounter` / `PrioritizedNetworkKeyCounter` も、最終形では hot path に残さない。
これらは `NetworkStorage.getAvailableStacks -> buildAvailableStacksTree -> buildFinalList` のための
一時 tree collapse object であり、再設計では通常 query の source にしない。

残せる用途は次に限定する。

- 移行中の adapter
- debug validation
- 管理外 storage poll の検証
- structureDirty / fullDirty rebuild の一時 scratch

ただし最終的な scratch も、`NetworkKeyCounter` ではなく reusable amount table へ置き換える。
通常の terminal / watcher / level emitter / Storage Bus projection は committed read model と changed key stream を読む。

## Storage API

内部の中心 API は `AEKey + long` の `MEStorage` に寄せる。
ただし hot path の集計 API は `KeyCounter` や `List<KeyAmount>` を返さない。
呼び出し側が渡す sink / cursor に流す。

```java
public interface MEStorage {
    long insert(AEKey what, long amount, Actionable mode, BaseActionSource source);

    long extract(AEKey what, long amount, Actionable mode, BaseActionSource source);

    void enumerateStacks(KeyAmountSink out);
}

public interface KeyAmountSink {
    void accept(AEKey key, long amount);
}
```

`enumerateStacks` は full rebuild / debug validation 用に残すが、hot path の前提にはしない。
watcher や level emitter が key 単位で必要とする full amount は、storage ではなく committed
`AmountIndex` から読む。

外部 storage の性能特性を表すため、追加 interface を用意する。

```java
public interface ObservableStorage extends AmountIndexedStorage {
    void setChangeSink(StorageChangeSink sink);
}

public interface StorageChangeSink {
    void recordExactDelta(AEKey key, long delta);

    void recordDirtyKey(AEKey key);

    void recordFullDirty();
}

public interface VersionedEnumerableStorage extends MEStorage {
    long getRevision();

    void getChangedKeysSince(long revision, StorageChangeSink out);
}

public interface LegacyPolledStorage extends MEStorage {
    int estimateScanCost();
}
```

扱いは次の優先順にする。

1. `ObservableStorage`: mounted storage から exact delta / dirty key / full dirty を受け取る。
2. `VersionedEnumerableStorage`: revision と changed key を使って部分更新する。
3. `LegacyPolledStorage`: 管理外 storage 用に server end の poll / full scan で差分を取る。
4. 何も実装しない storage: 管理外 fallback として構造変更時または低頻度 poll だけで full scan する。

AE2 本体、ae2fc、ThE など管理下の addon storage は 1 または 2 へ移行する。
`LegacyPolledStorage` は vanilla inventory や管理外 mod 用の隔離 fallback であり、
AE2 addon が dirty hint を出せない前提にはしない。

`ObservableStorage` は mounted storage の契約である。
`Actionable.MODULATE` の insert / extract で visible amount が変わる場合、storage は method return 前に
`StorageChangeSink` へ exact delta、dirty key、または full dirty を報告しなければならない。
void cell、formation plane、creative cell のように visible amount が変わらない storage は no-op sink でよい。
`NetworkStorage` は observable storage に対して before / after `getStoredAmount` fallback を行わない。
通知漏れは管理下 addon の bug として扱い、debug validation で検出する。

## NetworkStorage

`NetworkStorage` は storage mount の priority / filter / sticky / subnet edge を持つ。
insert / extract の正しさは現行 AE2 の semantics を維持するが、一覧生成とは分離する。

mount list は hot path では `List` iterator ではなく、priority / sticky / filter から作った配列を
structureDirty 時に再構築し、insert / extract は配列を for loop で走査する。
storage bus graph も同じく、通常 tick では構造変更時に作った plan 配列を読む。

insert は全量一覧を作らず、mount list と filter だけで実行する。

1. crafting output interceptor が受け取れるものを先に流す。
2. sticky / preferred storage を見る。
3. priority group ごとに preferred pass を見る。
4. 同じ priority group の fallback pass を見る。
5. `Actionable.MODULATE` で visible amount が変わった storage は、接続済み `StorageChangeSink` へ変更を報告する。

重要なのは、insert の最後で watcher に直接通知しないこと。
canonical `AEKey` を使った exact delta / dirty key / full dirty を network の dirty accumulator に記録し、flush に任せる。

extract は低 priority 側から取り出す。
取り出しで visible amount が変わった storage は insert と同じく `StorageChangeSink` へ変更を報告する。
`NetworkStorage` は変更量を推測するために mounted storage の前後 amount を読まない。

`Actionable.SIMULATE` は revision を進めない。dirty にも記録しない。

## DirtyAccumulator

network ごとに dirty を集約する。

```java
public final class DirtyAccumulator {
    private final AEKey2LongDeltaMap exactDeltas;
    private final AEKeySet dirtyKeys;
    private boolean fullDirty;
    private boolean structureDirty;
    private long revision;
}
```

分類は次の通り。

`exactDeltas`
: insert / extract で実量が分かる key。`AEKey -> delta` として flush 時に index へ加算できる。

`dirtyKeys`
: key が変わった可能性だけ分かるもの。flush 時に full amount を問い合わせて差分を確定する。

`fullDirty`
: 影響 key が不明。server end flush で full rebuild が必要。

`structureDirty`
: mount / unmount / subnet edge / filter / permission が変わった。graph index と amount index の再評価が必要。

同じ key の変更は tick 中に coalesce する。

```text
insert A +100
extract A -40
insert A +10
  -> one dirty entry: A +70
```

watcher には途中経過ではなく flush 後の final amount を送る。

`DirtyAccumulator` は tick ごとに新規作成しない。
内部配列を持つ reusable object とし、flush 時は active buffer と commit buffer を swap する。

## Flush

flush は network ごとに行う。server end で自動実行する。
正確な読み取りが server end より前に必要な経路では demand flush もできる。

```java
public void flush(FlushReason reason) {
    if (!hasVisibleConsumers() && reason == FlushReason.END_TICK) {
        markLazyDirty();
        return;
    }

    DirtyAccumulator dirty = swapDirtyBuffers();
    ChangedKeys changed = applyDirtyToAmountIndex(dirty);
    updateSecondaryIndexes(changed);
    publishWatcherChanges(changed);
    postStorageEventIfNeeded();
    dirty.clearKeepingCapacity();
}
```

`ChangedKeys` も `List<KeyAmount>` ではなく reusable buffer にする。

```java
public final class ChangedKeys {
    private AEKey[] keys;
    private long[] oldAmounts;
    private long[] newAmounts;
    private int size;
}
```

old / new amount をここで保持しておくと、watcher、level emitter、terminal diff packet、
storage bus projection が同じ amount lookup を繰り返さずに済む。

### tick 集約

flush は 1 tick の処理量を制限しない。
大きな network では server end に大きな再構築が発生してもよい。
ただし、同じ tick 内で同じ network の materialized view を何度も作らない。

- exact delta は server end で coalesce して一度だけ反映する。
- dirty key resolution は server end でまとめて行う。
- full rebuild が必要な場合も、dirty network ごとに server end で一度だけ行う。
- terminal / level emitter / storage monitor / crafting が同じ tick に何度 query しても、同じ revision の index を共有する。

これにより、ae2nh のような「watcher がある限り毎 tick 必ず全量 scan」ではなく、
dirty がある tick だけ rebuild し、master のような「insert / extract / getStorageList のたびに再構築・同期通知」
も避ける。

### visible consumer 判定

次のどれも存在しない場合、end tick で full index を更新しない。

- key watcher
- watch-all watcher
- terminal / crafting terminal subscription
- level emitter / storage monitor
- storage query subscription
- active UI が要求している cached list

この場合、dirty は保持したまま lazy にする。
次に `getCachedInventory` や terminal list が要求されたタイミングで demand flush し、その tick の
materialized view を一度だけ更新する。

### full rebuild

`fullDirty` / `structureDirty` で full rebuild が必要な場合も、`KeyCounter` を中間生成しない。
scratch の reusable amount table に storage enumeration を直接集約し、旧 `AmountIndex` と diff を取る。

```text
scratch.clearKeepingCapacity()
for mounted storage in projection plan:
  storage.enumerateStacks((key, amount) -> scratch.add(key, amount))

diff old AmountIndex vs scratch:
  changed keys -> ChangedKeys
swap scratch into AmountIndex
```

full rebuild が発生する tick の spike は許容するが、rebuild ごとに large object graph を作らない。

## Level Emitter

Level Emitter の赤石出力は、次の world tick start までに状態変更と neighbor update enqueue が終わればよい。
Minecraft 1.7.10 では AE2 の neighbor update は `Platform.notifyBlocksOfNeighbors` から world queue に
`BlockUpdate` を積み、次の `WORLD START` で実際の neighbor notify を行う。
したがって、Level Emitter の閾値判定は mutation path で即実行しなくてもよい。
server end flush で exact delta / dirty key を反映し、その tick の final amount で `updateState` 相当を実行すれば、
次の `WORLD START` に間に合い、赤石更新の tick は増えない。

同 tick 内で最終差分が 0 の場合は通知しなくてよい。
これは中間状態ではなく最終的な赤石出力が同じであるため、意図した coalesce とみなす。

Level Emitter は watcher の一種として実装してもよいが、性能上は専用 index に分ける。

```java
public final class LevelEmitterIndex {
    private final Object2ObjectMap<AEKey, SubscriberList> exactKeyEmitters;
    private final AggregateEmitterIndex aggregates;
}
```

exact key の emitter は changed `AEKey` から直接引く。
fuzzy / type total / all items total は、`AmountIndex` の補助 aggregate を commit 時に更新し、
aggregate value が閾値を跨いだ emitter だけ評価する。
Level Emitter は可能な限り `watchAll` に入れない。
exact key、fuzzy family、type total、total amount のような条件ごとに `LevelEmitterIndex` へ登録し、
changed key / aggregate bucket から直接評価する。

## Watcher

watcher は key 単位の購読として扱う。
`watchAll` は terminal list の簡易版ではなく、flush 後の changed key stream を受け取る購読にする。

```java
public final class WatchRegistry {
    private final Object2ObjectMap<AEKey, SubscriberList> keyed;
    private final SubscriberList watchAll;
}
```

通知は flush 時に行う。

1. dirty key ごとに old amount と new amount を比較する。
2. 差があれば changed key と diff を作る。
3. key watcher に new full amount と diff を渡す。
4. watch-all watcher に同じ changed key を渡す。

このとき full amount は `AmountIndex` から読む。watcher 通知のために network 全体を scan しない。

watcher が多い world では、watcher lookup 自体の map / copy が支配的になりうる。
そのため、flush 中に `watchers.toArray(...)` のような防御コピーをしない設計にする。

```java
public final class SubscriberList {
    private StackWatcher[] watchers;
    private int size;
    private boolean hasTombstones;
}
```

remove は即座に配列を詰めず tombstone にし、flush 後または一定比率を超えた時だけ compact する。

## Terminal index

terminal 表示用の server 側処理は watcher 通知とは別の diff / serial 管理として扱う。

```java
public final class TerminalIndex {
    private final IncrementalUpdateHelper serials;
    private final Set<AEKey> dirtyKeys;
    private Set<AEKey> previousCraftables;
}
```

`TerminalIndex` は server 側で次だけを担当する。

- network-backed terminal では `StorageMonitor` の cached inventory と watcher dirty key を読む。
- portable / non-grid terminal では従来通り snapshot diff に fallback する。
- 既存の `TerminalInventoryEntry` packet 形状に full / incremental entry を流す。

terminal の検索・ソート・ページングは server に移さない。
client は従来通り `ItemRepo` が受け取った entry を保持し、search string、sort setting、view mode、page 表示を処理する。
このため `TerminalQuery` / server-side page API / server-side search index / server-side sort index は設計対象から外す。

## Storage Bus と subnet

Storage Bus on Interface / subnet は、`getAvailableStacks` の再帰呼び出しではなく、
StorageGraph の edge として表現する。

```java
public final class StorageGraph {
    private final NetworkStorage owner;
    private final StorageEdge[] edges;
}

public final class StorageEdge {
    private final NetworkStorage from;
    private final NetworkStorage to;
    private final KeyFilter visibleFilter;
    private final AccessRestriction access;
    private long seenToRevision;
}
```

Storage Bus は外部 network の `AmountIndex` を直接再計算しない。
参照先 network の revision と、edge filter の revision を見て、必要な差分だけ取り込む。

```text
subnet changed keys: A, B, C
storage bus filter: only A, C
parent network dirty: A, C
```

循環 network は graph traversal の visited set で扱う。
ただし traversal は hot path の全量集計ではなく、structureDirty 時の graph plan 作成に寄せる。

同じ subnet が複数 edge から見える場合、source network の view 内で同じ `NetworkStorage` を二重計上しない。
この責務は `NetworkKeyCounter` 的な一時 object ではなく、`StorageGraph` の projection plan が持つ。

changed key propagation でも `List<AEKey>` を作らない。
child network の `ChangedKeys` cursor を edge ごとに読み、filter を通った `AEKey` だけ parent の
`DirtyAccumulator` に加算する。
canonical `AEKey` は network 間で共有できるため、parent / child 間の id translation は不要である。

二重計上防止のために commit ごとに `HashSet<AEKey>` を作らない。
projection plan は構造変更時に作り、通常 tick では immutable array plan を読むだけにする。
同じ changed key が複数 edge から parent に届く場合の dedupe は、reusable な `AEKey -> seenEpoch` marker を使う。
marker map は clear せず epoch を進めて再利用する。

## 外部 storage

外部 storage は、変更可能な範囲と変更不能な範囲を分けて扱う。

AE2 本体、ae2fc、ThE など管理下 addon の storage は、新しい storage change 契約へ移行し、
`insert` / `extract` で確定した変更と、外部要因で変化した key を network に渡せるようにする。

vanilla inventory や管理外 mod の inventory は変更できないため、通知漏れを前提にした fallback として扱う。

管理外 polled storage は次の方針にする。

- 通知が来たら dirty hint として扱う。
- 通知がなくても低頻度 poll する。
- poll は server end にまとめる。
- terminal がその storage の内容を表示中なら poll priority を上げる。
- level emitter が見ている key だけは storage 固有の exact probe がある場合に優先確認する。

## 構造変更

mount / unmount / cell 挿抜 / storage bus 接続先変更は、内容 delta が大きい可能性がある。
ここは exact delta でも expensive なので、transaction と flush commit を分ける。

```text
mount cell
  -> add storage to graph immediately for insert/extract correctness
  -> mark structureDirty
  -> enqueue inventory scan job
  -> scan cell contents during server end flush
  -> publish visible changes after final commit
```

ただし、正しさが必要な操作では demand flush できる。

## Crafting

crafting は storage contents と混ぜない。

- stored amount は `AmountIndex`
- craftable keys は `CraftingIndex`
- active crafting / pending / requestable は `CraftingPlanIndex`

terminal 表示ではこれらを view layer で合成する。
storage watcher は stored amount の変化を見る。
crafting watcher は craftable / job state の変化を見る。
crafting output interceptor は insert path の先頭に残すが、storage list の source にはしない。
これにより、crafted output の受け取りと terminal の在庫一覧が同じ list rebuild に依存しない。

## 正しさ

### read-your-write

同じ tick 内で insert / extract した直後に同じ network へ問い合わせる場合、
`AmountIndex` が未 flush でも正しい値を返せる必要がある。

方法は二つある。

1. `AmountIndex` へ exact delta を即時加算し、通知だけ遅延する。
2. query 時に `base snapshot + pending exact deltas` を重ねて読む。

推奨は 2。
`amountOf(key)` は `baseAmount + pendingDelta(key)` で安く読める。
一方、Storage Bus projection のように複数 key を走査する query は、pending dirty がある場合に demand flush して
committed index を更新してから読む。

### demand flush

通常は server end flush で十分である。
ただし server end より前に正確な値が必要な経路では demand flush できる。

- crafting simulation が正確な stored amount を要求する場合
- terminal 初期 full update で cached inventory を読む場合
- level emitter が対象 key の閾値判定を行う場合
- storage bus が接続先 network の key amount を参照する場合

demand flush はその network の dirty をその場で commit してよい。
ただし、同じ tick 内で一度 commit 済みなら再構築せず、既存 revision を使う。

### 通知漏れ

AE2 と管理下 addon の storage では、通知漏れは bug として扱う。
debug mode では低頻度 snapshot validation を走らせて exact delta / dirty key の漏れを検出できるようにする。

## データ構造

`AEKey` は immutable で、hash を生成時に固定する。
item key は item id、meta、正規化済み NBT 参照、必要なら ore / fuzzy 補助情報への lazy reference を持つ。

内部 hot path でも key identity は `AEKey` を使う。
ただし、`ItemStack` / `FluidStack` から毎回新しい key object を作らない。
境界 adapter で canonical `AEKey` に正規化し、その後は同じ `AEKey` instance を使い回す。

`AmountIndex` は reusable table を使う。

```java
public final class AmountIndex {
    private final AEKey2LongAmountTable amounts;
    private final AEKeySet[] nonZeroKeysByType;
    private final ItemFuzzyIndex itemFuzzyIndex;
    private long revision;
}
```

`AmountIndex` の実体は pre-size した `Object2LongOpenHashMap<AEKey>` などを wrapper 越しに使う。
wrapper は entry object を生成しない cursor iteration と `clearKeepingCapacity()` を提供する。
必要になった場合だけ、canonical `AEKey` 前提の専用 table へ差し替える。

`nonZeroKeysByType` は type total などの補助 index である。
順序は不要なので、dense `AEKey[]` + reusable position map で O(1) remove できる形にする。

hot path では次を禁止する。

- `new KeyCounter()` を query ごとに作る。
- watcher 通知のたびに subscriber set を `toArray` する。
- changed key propagation のために `HashSet<AEKey>` を作る。
- packet 作成前に一度 full Java object list へ変換する。

## 移行方針

### Phase 1: 計測と責務分離

- `StorageMonitor.updateCachedStacks` の rebuild 回数、key 数、Storage Bus edge 数を計測する。
- watcher 数、watch-all 数、terminal listener 数を network ごとに計測する。
- `KeyCounter` / `Object2LongOpenHashMap` / `toArray` / `List<KeyAmount>` の allocation と copy 回数を計測する。
- `NetworkStorage.getAvailableStacks` の呼び出し元を用途別に分け、最終的には debug / rebuild 専用に縮小する。

### Phase 2: canonical AEKey read model

- `ItemStack` / `FluidStack` から canonical `AEKey` へ正規化する境界を明確にする。
- `AmountIndex` を canonical `AEKey -> amount` で持つ。
- `KeyCounter` 互換の出力は adapter に閉じ込め、内部 API は sink / cursor にする。

### Phase 3: dirty accumulator 導入

- 移行中は既存 `StorageMonitor` に dirty accumulator を追加して挙動を切り替える。
- managed mounted storage は `ObservableStorage` として insert / extract 中に exact delta / dirty key / full dirty を報告する。
- watcher 通知は flush に寄せる。
- まだ full scan fallback は残す。
- dirty は canonical `AEKey` ベースで coalesce し、flush 後も map capacity を保持する。
- ただし最終的には `StorageMonitor` から dirty / watch / terminal / level emitter の責務を分解する。

### Phase 4: key watcher の key 単位解決

- watcher が購読している key だけを優先的に amount resolve する。
- watch-all は changed key stream として扱う。
- watcher がいるだけで full list rebuild する経路を削る。
- watcher subscriber list は tombstone + compact にし、通知時 `toArray` をなくす。

### Phase 5: Storage Bus graph projection

- `NetworkKeyCounter` / `PrioritizedNetworkKeyCounter` の責務を `StorageGraph` / `GraphProjection` へ移す。
- subnet revision と edge filter から dirty propagation する。
- hot path の `buildAvailableStacksTree(...).buildFinalList(...)` をなくす。
- projection dedupe は reusable `AEKey -> seenEpoch` にし、`HashSet<AEKey>` を作らない。
- `NetworkKeyCounter` / `PrioritizedNetworkKeyCounter` は Phase 8 で削除済み。

### Phase 6: 管理外 external storage の server-end polling

- Storage Bus に接続された管理外 inventory を server end poll / full scan できるようにする。
- poll interval と priority を consumer の有無で変える。
- debug validation を追加する。

### Phase 7: TerminalIndex

- terminal の server-side diff / serial 管理を `TerminalIndex` へ移す。
- network-backed terminal は `StorageMonitor` の cached inventory と watcher dirty key を読む。
- portable / non-grid terminal は従来通り snapshot diff fallback を使う。
- terminal の検索・ソート・ページングは従来通り client `ItemRepo` が行う。

### Phase 8: cleanup / validation / hot-path audit

- Phase 1-7 の通常経路に old counter tree-scan が残っていないか確認する。
- `NetworkKeyCounter` / `PrioritizedNetworkKeyCounter` / `StorageScanContext` は削除済みであることを確認する。
- 既存 debug validation と compileable regression coverage で Storage Bus projection、管理外 poll、terminal diff の
  不整合検出が足りているか確認する。
- 残っている full scan fallback を分類し、仕様上必要な fallback と後続最適化候補を分ける。
- 検索・ソート・ページングは client `ItemRepo` 側維持を再確認し、server 側 query 化しない。

Phase 8 audit の分類基準は次。

- 必要な complete-list read: storage contents 表示、crafting snapshot、I/O Port transfer enumeration など、
  明示的に全内容を要求する経路。
- 設計上の projection read: `StorageGraphProjection` が local mount を集計し、external network recursion は
  projection hook で処理する経路。
- debug / validation read: 不整合検出用の fresh snapshot。
- 後続最適化候補: exact key amount で十分な terminal 操作、capability total、export bus availability など。

### Phase 9: 最終構造整理 / allocation hot-path cleanup

Phase 8 までで通常経路の旧 counter tree-scan は削除済みだが、実装はまだ段階移行の形が残る。
Phase 9 では、Phase 1-7 の成果を壊さず、最終設計の責務分解と hot path allocation 削減へ寄せる。

- `StorageMonitor` を facade へ縮小し、dirty / amount index / watch / terminal / level emitter の責務を
  独立した component へ移す。
  `StorageMonitor` が `cachedStacks`、pending delta、watcher registry、flush 統計を直接抱える状態を解消する。
- `StorageGraphProjection` を query ごとの実行器から、structureDirty 時に構築する projection plan へ寄せる。
  通常 tick / complete-list demand read では immutable array plan と reusable marker を読むだけにする。
- priority projection の ordering を `IdentityHashMap` の iteration order に依存しない形へ明確化する。
  shared subnet / diamond path / filter path で複数 network priority が競合する場合の deterministic な比較規則を
  regression coverage とともに固定する。
- mutation path の listener fanout で `new ArrayList<>(listeners)` を作らない。
  listener remove during callback を許容する tombstone / compact 型 subscriber list へ寄せる。
- terminal dirty key / craftable diff / serial 管理の `HashSet` コピーを削る。
  network-backed terminal は changed key cursor を直接 consume し、portable / non-grid fallback だけ snapshot diff を残す。
- `IncrementalUpdateHelper` の serial map / changes set を reusable cursor-friendly な構造へ寄せる。
  full update / incremental update の packet 形状は変えない。
- exact key amount で十分な操作経路を complete-list read から外す。
  例: `ContainerMEMonitorable.getAvailableStack`、targeted container/tool probe、capability total、export bus availability。
- I/O Port など明示的に全内容列挙が必要な経路は complete-list read として残すが、priority traversal 内の
  per-loop `HashSet` / temporary `KeyCounter` を reusable scratch へ置き換える。
- managed addon storage 向けに `ObservableStorage` / dirty-key 契約の未移行箇所を洗い出し、
  AE2 core だけが change sink 通知へ対応している中途半端な状態を解消する。
- allocation profile で、idle terminal、keyed watcher tick、single-key insert/extract、Storage Bus subnet projection の
  object allocation が changed key 数または明示的 complete-list read にだけ比例することを確認する。

## 期待される効果

| 操作 | 現状の悪いケース | 再設計後 |
| --- | --- | --- |
| watcher あり idle network | 毎 tick full scan | ほぼ 0 |
| 1 key insert / extract | full scan または同期通知波及 | dirty delta 1件 |
| level emitter 1個 | full list 差分 | 対象 key amount resolve |
| terminal open | container が backing storage を直接 full scan | cached inventory から full `TerminalInventoryEntry` を送る |
| terminal 検索・ソート・ページング | client `ItemRepo` で処理 | client `ItemRepo` で処理 |
| storage bus subnet | 再帰 tree build + final collapse | revision 差分 propagation |
| 管理下 addon storage | addon 側実装次第で同期 scan | `ObservableStorage` の exact delta / dirty key / full dirty |
| 管理外 external inventory | scan が大きいと tick spike | server end poll / full scan |
| watcher 多数 | mutation ごとに watcher set copy / notify | changed key ごとに subscriber array を直接走査 |

## リスク

- index と live storage の二重状態を持つため、revision 管理を誤ると表示だけ古くなる。
- full rebuild が必要な dirty network では server end に大きな spike が出る可能性がある。
- 管理下 addon の storage change 契約を同時に更新する必要があるため、AE2 本体だけの変更では完結しない。
- 管理外 mod が同期 `postChange` を前提に副作用を起こしている場合、Storage Bus fallback 層で吸収が必要。
- Storage Bus graph projection は実装が複雑で、循環・複数 edge・filter 合成のテストが必須。
- exact delta と dirty hint が混在するため、debug validation がないと不整合検出が難しい。
- reusable collection は実装を誤ると通常の使い捨て collection よりバグりやすい。
- canonical `AEKey` 化しても、境界 adapter で毎回 `ItemStack` / `FluidStack` から key を作り直すと効果が薄れる。

## 必須テスト

- watcher がある idle network で full scan が発生しない。
- level emitter が購読 key の insert / extract にだけ反応する。
- watch-all が同 tick 内の複数変更を final diff として一度だけ受け取る。
- terminal が cell 挿抜直後に正しい初期 page を表示する。
- Storage Bus on Interface の三角形 network で二重計上しない。
- Storage Bus filter が subnet dirty key propagation に正しく適用される。
- 管理下 addon storage が外部要因で変化した場合、dirty key / revision により terminal / level emitter が更新される。
- 管理外 chest に外部から item が入った場合、poll により最終的に terminal / level emitter が更新される。
- crafting simulation は pending dirty があっても正しい amount を読む。
- mount / unmount 中の insert / extract が失われない。
- 同 key に 1 tick で大量 insert / extract しても watcher 通知は final diff 1 回になる。
- 特定 key watcher が大量にある場合でも、通知時に subscriber 配列コピーが発生しない。
- terminal の検索・ソート・ページングが server 側に移っていない。
- terminal idle tick で backing storage の full scan が発生しない。
- Storage Bus projection で changed key dedupe に `HashSet<AEKey>` が生成されない。
- profile / allocation 計測で、dirty commit の object allocation が changed key 数に比例して増えない。

## まとめ

理想形は、master の `postChange` 方式へ単純に戻すことではない。

master は現在の `StorageMonitor.updateCachedStacks` より差分駆動に近いが、
変更発生時に同期的に watcher / listener へ通知し、必要に応じてその場で full amount を引く。
これは小規模 network では十分速いが、GTNH の巨大 network、Storage Bus subnet、管理外 external storage では
mutation path の tail latency と同期スパイクが残る。

パフォーマンス優先で設計するなら、mutation path は canonical `AEKey` 単位の delta / dirty / revision 更新だけに抑え、
flush で coalesce し、watcher / terminal / subnet projection を用途別 index から更新する。
全量 scan は構造変更や管理外 storage validation の fallback として残すが、通常 tick の前提にはしない。
