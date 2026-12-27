package mcjty.rftoolsstorage.modules.scanner.blocks;

import net.neoforged.neoforge.transfer.item.ItemUtil;
import net.minecraft.util.Prediction;
import mcjty.lib.varia.InventoryTools;
import mcjty.lib.varia.CapabilityTools;
import com.google.common.base.Function;
import mcjty.lib.api.container.DefaultContainerProvider;
import mcjty.lib.api.infusable.DefaultInfusable;
import mcjty.lib.api.infusable.IInfusable;
import mcjty.lib.bindings.GuiValue;
import mcjty.lib.bindings.Value;
import mcjty.lib.blockcommands.Command;
import mcjty.lib.blockcommands.ResultCommand;
import mcjty.lib.blockcommands.ServerCommand;
import mcjty.lib.container.GenericItemHandler;
import mcjty.lib.tileentity.Cap;
import mcjty.lib.tileentity.CapType;
import mcjty.lib.tileentity.GenericEnergyStorage;
import mcjty.lib.tileentity.TickingTileEntity;
import mcjty.lib.typed.Key;
import mcjty.lib.typed.Type;
import mcjty.lib.typed.TypedMap;
import mcjty.lib.varia.*;
import mcjty.rftoolsbase.api.compat.JEIRecipeAcceptor;
import mcjty.rftoolsbase.api.infoscreen.IInformationScreenInfo;
import mcjty.rftoolsbase.api.storage.IInventoryTracker;
import mcjty.rftoolsbase.api.storage.IStorageScanner;
import mcjty.rftoolsstorage.RFToolsStorage;
import mcjty.rftoolsstorage.craftinggrid.*;
import mcjty.rftoolsstorage.modules.craftingmanager.blocks.CraftingManagerTileEntity;
import mcjty.rftoolsstorage.modules.craftingmanager.system.CraftingSystem;
import mcjty.rftoolsstorage.modules.scanner.StorageScannerConfiguration;
import mcjty.rftoolsstorage.modules.scanner.StorageScannerModule;
import mcjty.rftoolsstorage.modules.scanner.data.StorageScannerData;
import mcjty.rftoolsstorage.modules.scanner.tools.CachedItemCount;
import mcjty.rftoolsstorage.modules.scanner.tools.CachedItemKey;
import mcjty.rftoolsstorage.modules.scanner.tools.InventoryAccessSettings;
import mcjty.rftoolsstorage.modules.scanner.tools.SortingMode;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponentGetter;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.resources.ResourceKey;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.common.util.Lazy;
import net.neoforged.neoforge.transfer.ResourceHandler;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.neoforge.transfer.item.PlayerInventoryWrapper;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.tuple.Pair;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.stream.Stream;

import static mcjty.lib.container.GenericItemHandler.slot;
import static mcjty.rftoolsstorage.modules.scanner.blocks.StorageScannerContainer.CONTAINER_FACTORY;

import static mcjty.lib.setup.Registration.ITEM_ENERGY;

import static mcjty.lib.setup.Registration.ITEM_INFUSABLE;

public class StorageScannerTileEntity extends TickingTileEntity implements CraftingGridProvider, JEIRecipeAcceptor, IStorageScanner {

    public static final Key<Integer> PARAM_INDEX = new Key<>("index", Type.INTEGER);
    public static final Key<BlockPos> PARAM_POS = new Key<>("pos", Type.BLOCKPOS);
    public static final Key<Boolean> PARAM_VIEW = new Key<>("view", Type.BOOLEAN);

    @GuiValue
    public static final Value<?, Boolean> EXPORT = Value.create("export", Type.BOOLEAN, StorageScannerTileEntity::isExportToCurrent, StorageScannerTileEntity::setExportToCurrent);
    @GuiValue
    public static final Value<?, Integer> VALUE_RADIUS = Value.create("radius", Type.INTEGER, StorageScannerTileEntity::getRadius, StorageScannerTileEntity::setRadius);
    @GuiValue
    public static final Value<StorageScannerTileEntity, String> SORT_MODE = Value.createEnum("sortMode", SortingMode.values(), StorageScannerTileEntity::getSortMode, StorageScannerTileEntity::setSortMode);

    // Client side data returned by CMD_SCANNER_INFO
    public long rfReceived = 0;
    public boolean exportToCurrentReceived = false;

    private final FakePlayerGetter lazyPlayer = new FakePlayerGetter(this, "rftools_storage");

    public static final int XNETDELAY = 40;

    private final CraftingSystem craftingSystem = new CraftingSystem(this);
    private List<BlockPos> inventories = new ArrayList<>();
    private List<BlockPos> craftingInventories = null; // Subset of 'inventories' with all the crafting managers
    private final Set<BlockPos> inventoriesFromXNet = new HashSet<>();

    // This data is fed directly by the storage channel system (XNet) and is
    // cleared automatically if that system stops or is disabled
    private Map<BlockPos, InventoryAccessSettings> xnetAccess = Collections.emptyMap();
    private int xnetDelay = XNETDELAY;      // Timer to control when to clear the above

    private final Map<CachedItemKey, CachedItemCount> cachedCounts = new HashMap<>();
    private final Set<BlockPos> routable = new HashSet<>();

    private static final BlockPos ALL_STARRED = new BlockPos(-1, -1, -1);
    private BlockPos lastSelectedInventory = null;

    // Indicates if for this storage scanner the inventories should be shown wide
    @GuiValue
    public static final Value<?, Boolean> WIDEVIEW = Value.create("openWideView", Type.BOOLEAN, StorageScannerTileEntity::isOpenWideView, StorageScannerTileEntity::setOpenWideView);

    private final Lazy<IInformationScreenInfo> infoScreenInfo = Lazy.of(this::createScreenInfo);

    private final GenericEnergyStorage energyStorage = new GenericEnergyStorage(this, true, StorageScannerConfiguration.MAXENERGY.get(), StorageScannerConfiguration.RECEIVEPERTICK.get());
    @Cap(type = CapType.ENERGY)
    private static final Function<StorageScannerTileEntity, GenericEnergyStorage> ENERGY_CAP = tile -> tile.energyStorage;

    private final GenericItemHandler items = GenericItemHandler.create(this, CONTAINER_FACTORY)
            .insertable(slot(StorageScannerContainer.SLOT_IN_AUTO))
            .build();
    @Cap(type = CapType.ITEMS)
    private static final Function<StorageScannerTileEntity, GenericItemHandler> ITEM_CAP = tile -> tile.items;

    @Cap(type = CapType.CONTAINER)
    private static final Function<StorageScannerTileEntity, MenuProvider> screenHandler = be -> new DefaultContainerProvider<StorageScannerContainer>("Storage Scanner")
            .containerSupplier((windowId, player) -> StorageScannerContainer.create(windowId, be.getBlockPos(), be, player))
            .energyHandler(() -> be.energyStorage)
            .itemHandler(() -> be.items)
            .setupSync(be);

    private final DefaultInfusable infusable = new DefaultInfusable(StorageScannerTileEntity.this);
    @Cap(type = CapType.INFUSABLE)
    private static final Function<StorageScannerTileEntity, IInfusable> INFUSABLE_CAP = tile -> tile.infusable;

    private final CraftingGrid craftingGrid = new CraftingGrid();

    // If set this is a dummy tile entity
    private ResourceKey<Level> dummyType = null;

    public StorageScannerTileEntity(BlockPos pos, BlockState state) {
        super(StorageScannerModule.STORAGE_SCANNER.be().get(), pos, state);
        int radius = (StorageScannerConfiguration.xnetRequired.get() && RFToolsStorage.setup.xnet) ? 0 : 1;
        setData(StorageScannerModule.STORAGE_SCANNER_DATA, StorageScannerData.DEFAULT.withRadius(radius));
    }

    // Used for a dummy tile entity (tablet usage)
    public StorageScannerTileEntity(ResourceKey<Level> type, BlockPos pos) {
        this(pos, StorageScannerModule.STORAGE_SCANNER.block().get().defaultBlockState());
        dummyType = type;
    }

    @Override
    public void storeRecipe(int index) {
        getCraftingGrid().storeRecipe(index);
    }

    @Override
    public void setRecipe(int index, ItemStack[] stacks) {
        craftingGrid.setRecipe(index, stacks);
        setChanged();
    }

    public GenericItemHandler getItems() {
        return items;
    }

    @Override
    public CraftingGrid getCraftingGrid() {
        return craftingGrid;
    }

    @Override
    public void markInventoryDirty() {
        setChanged();
    }

    @Override
    @Nonnull
    public List<Pair<ItemStack, Integer>> craft(Player player, int n, boolean test) {
        RFCraftingRecipe activeRecipe = craftingGrid.getActiveRecipe();
        return craft(player, n, test, activeRecipe);
    }

    @Nonnull
    public List<Pair<ItemStack, Integer>> craft(Player player, int n, boolean test, RFCraftingRecipe activeRecipe) {
        InventoriesItemSource itemSource = new InventoriesItemSource()
                .add(PlayerInventoryWrapper.of(player), 0);
        inventories.stream()
                .filter(p -> isOutputFromGui(p) && isRoutable(p))
                .filter(this::canAccessInventory)
                .forEachOrdered(p -> {
                    BlockEntity tileEntity = level.getBlockEntity(p);
                    if (tileEntity instanceof CraftingManagerTileEntity) {
                        // @todo crafting manager
                    } else if (tileEntity != null && !(tileEntity instanceof StorageScannerTileEntity)) {
                        var handler = CapabilityTools.getItemCapabilitySafe(tileEntity);
                        if (handler != null) {
                            itemSource.add(handler, 0);
                        }
                    }
                });

        if (test) {
            return StorageCraftingTools.testCraftItems(player, n, activeRecipe, itemSource);
        } else {
            StorageCraftingTools.craftItems(player, n, activeRecipe, itemSource);
            return Collections.emptyList();
        }
    }

    @Override
    public void setGridContents(List<ItemStack> stacks) {
        if (!RecipeDataLimits.accepts(level, stacks)) {
            return;
        }
        for (int i = 0; i < RecipeDataLimits.RECIPE_SLOTS; i++) {
            craftingGrid.getCraftingGridInventory().setStackInSlot(i, stacks.get(i));
        }
        setChanged();
    }

    @Nonnull
    public GenericEnergyStorage getEnergyStorage() {
        return energyStorage;
    }

    private long getStoredPower() {
        return energyStorage.getEnergy();
    }

    private void consumeEnergy(long e) {
        energyStorage.consumeEnergy(e);
    }

    @Override
    protected void tickServer() {
        craftingSystem.tick(level);

        xnetDelay--;
        if (xnetDelay < 0) {
            // If there was no update from XNet for a while then we assume we no longer have information
            xnetAccess = Collections.emptyMap();
            xnetDelay = XNETDELAY;
        }

        if (!items.getStackInSlot(StorageScannerContainer.SLOT_IN).isEmpty()) {
            if (getStoredPower() < StorageScannerConfiguration.rfPerInsert.get()) {
                return;
            }

            ItemStack stack = items.getStackInSlot(StorageScannerContainer.SLOT_IN);
            stack = injectStackInternal(stack, getData(StorageScannerModule.STORAGE_SCANNER_DATA).exportC(), this::isInputFromGui);
            items.setStackInSlot(StorageScannerContainer.SLOT_IN, stack);

            consumeEnergy(StorageScannerConfiguration.rfPerInsert.get());
        }
        if (!items.getStackInSlot(StorageScannerContainer.SLOT_IN_AUTO).isEmpty()) {
            if (getStoredPower() < StorageScannerConfiguration.rfPerInsert.get()) {
                return;
            }

            ItemStack stack = items.getStackInSlot(StorageScannerContainer.SLOT_IN_AUTO);
            stack = injectStackInternal(stack, false, this::isInputFromAuto);
            items.setStackInSlot(StorageScannerContainer.SLOT_IN_AUTO, stack);

            consumeEnergy(StorageScannerConfiguration.rfPerInsert.get());
        }
    }

    @Override
    public ItemStack injectStackFromScreen(ItemStack stack, Player player) {
        if (getStoredPower() < StorageScannerConfiguration.rfPerInsert.get()) {
            player.sendSystemMessage(ComponentFactory.literal(ChatFormatting.RED + "Not enough power to insert items!"));
            return stack;
        }
        if (!checkForRoutableInventories()) {
            player.sendSystemMessage(ComponentFactory.literal(ChatFormatting.RED + "There are no routable inventories!"));
            return stack;
        }
        stack = injectStackInternal(stack, false, this::isInputFromScreen);
        if (stack.isEmpty()) {
            consumeEnergy(StorageScannerConfiguration.rfPerInsert.get());
            SoundTools.playSound(level, SoundEvents.ITEM_PICKUP, getBlockPos().getX(), getBlockPos().getY(), getBlockPos().getZ(), 1.0f, 3.0f);
        }
        return stack;
    }

    private boolean checkForRoutableInventories() {
        return inventories.stream()
                .filter(p -> isValid(p) && (!p.equals(getBlockPos()) && isRoutable(p)) && LevelTools.isLoaded(level, p))
                .anyMatch(p -> level.getBlockEntity(p) != null);
    }

    private ItemStack injectStackInternal(ItemStack stack, boolean toSelected, @Nonnull Function<BlockPos, Boolean> testAccess) {
        if (toSelected && lastSelectedInventory != null && !ALL_STARRED.equals(lastSelectedInventory)) {
            if (!inventories.contains(lastSelectedInventory) || !canAccessInventory(lastSelectedInventory)) {
                return stack;
            }
            // Try to insert into the selected inventory
            BlockEntity te = level.getBlockEntity(lastSelectedInventory);
            if (te != null && !(te instanceof StorageScannerTileEntity)) {
                if (testAccess.apply(lastSelectedInventory) && getInputMatcher(lastSelectedInventory).test(stack)) {
                    stack = InventoryTools.insertItem(level, lastSelectedInventory, null, stack);
                    if (stack.isEmpty()) {
                        return stack;
                    }
                }
            }
            return stack;
        }
        final ItemStack finalStack = stack;
        Iterator<BlockEntity> iterator = inventories.stream()
                .filter(p -> testAccess.apply(p) && !p.equals(getBlockPos()) && isRoutable(p) && LevelTools.isLoaded(level, p) && getInputMatcher(p).test(finalStack))
                .map(level::getBlockEntity)
                .filter(te -> te != null && !(te instanceof StorageScannerTileEntity) && !(te instanceof CraftingManagerTileEntity))
                .iterator();
        while (!stack.isEmpty() && iterator.hasNext()) {
            BlockEntity te = iterator.next();
            stack = InventoryTools.insertItem(level, te.getBlockPos(), null, stack);
        }
        return stack;
    }

    /**
     * Give a stack matching the input stack to the player containing either a single
     * item or else a full stack
     *
     * @param stack
     * @param single
     * @param player
     */
    @Override
    public void giveToPlayerFromScreen(ItemStack stack, boolean single, Player player) {
        if (stack.isEmpty()) {
            return;
        }
        if (getStoredPower() < StorageScannerConfiguration.rfPerRequest.get()) {
            player.sendSystemMessage(ComponentFactory.literal(ChatFormatting.RED + "Not enough power to request items!"));
            return;
        }

        final int[] cnt = {single ? 1 : stack.getMaxStackSize()};
        int orig = cnt[0];
        inventories.stream()
                .filter(this::isOutputFromScreen)
                .map(this::getItemHandlerAt)
                .forEachOrdered(handler -> {
                    if (handler != null) {
                        for (int i = 0; i < handler.size(); i++) {
                            ItemStack itemStack = ItemUtil.getStack(handler, i);
                            if (isItemEqual(stack, itemStack)) {
                                ItemStack received = InventoryTools.extractItem(handler, i, cnt[0], false);
                                giveItemToPlayer(player, cnt, received);
                            }
                        }
                    };
                });
        if (orig != cnt[0]) {
            consumeEnergy(StorageScannerConfiguration.rfPerRequest.get());
            SoundTools.playSound(level, SoundEvents.ITEM_PICKUP, getBlockPos().getX(), getBlockPos().getY(), getBlockPos().getZ(), 1.0f, 1.0f);
        }
    }

    private boolean giveItemToPlayer(Player player, int[] cnt, ItemStack received) {
        if (!received.isEmpty() && cnt[0] > 0) {
            cnt[0] -= received.getCount();
            giveToPlayer(received, player);
            return true;
        }
        return false;
    }

    private boolean giveToPlayer(ItemStack stack, Player player) {
        if (stack.isEmpty()) {
            return false;
        }
        if (!player.getInventory().add(stack)) {
            player.drop(stack, false, Prediction.SERVER_ONLY);
        }
        return true;
    }

    @Override
    public int countItems(Predicate<ItemStack> matcher, boolean starred, @Nullable Integer maxneeded) {
        final int[] cc = {0};
        inventories.stream()
                .filter(p -> isValid(p) && ((!starred) || isRoutable(p)) && LevelTools.isLoaded(level, p))
                .map(level::getBlockEntity)
                .filter(te -> te != null && !(te instanceof StorageScannerTileEntity) && !(te instanceof CraftingManagerTileEntity))
                .allMatch(te -> {
                    InventoryTools.getItems(te, matcher)
                            .forEach(s -> cc[0] += s.getCount());
                    if (maxneeded != null && cc[0] >= maxneeded) {
                        return false;
                    }
                    return true;
                });
        return cc[0];
    }

    @Nonnull
    @Override
    public ItemStack getItem(Predicate<ItemStack> matcher, boolean starred) {
        return inventories.stream()
                .filter(p -> isValid(p) && ((!starred) || isRoutable(p)) && LevelTools.isLoaded(level, p))
                .map(level::getBlockEntity)
                .filter(te -> te != null && !(te instanceof StorageScannerTileEntity) && !(te instanceof CraftingManagerTileEntity))
                .map(te -> InventoryTools.getFirstMatchingItem(te, matcher))
                .filter(s -> !s.isEmpty())
                .findFirst()
                .orElse(ItemStack.EMPTY);
    }

    @Override
    public int countItems(ItemStack match, boolean routable) {
        return countItems(match, routable, null);
    }

    @Override
    public int countItems(ItemStack stack, boolean starred, @Nullable Integer maxneeded) {
        if (stack.isEmpty()) {
            return 0;
        }
        Iterator<BlockEntity> iterator = inventories.stream()
                .filter(p -> isValid(p) && ((!starred) || isRoutable(p)) && LevelTools.isLoaded(level, p))
                .map(level::getBlockEntity)
                .filter(te -> te != null && !(te instanceof StorageScannerTileEntity) && !(te instanceof CraftingManagerTileEntity))
                .iterator();

        int cnt = 0;
        while (iterator.hasNext()) {
            BlockEntity te = iterator.next();
            Integer cachedCount = null;
            if (te instanceof IInventoryTracker tracker) {
                CachedItemCount itemCount = cachedCounts.get(new CachedItemKey(te.getBlockPos(), stack.getItem(), 0 /* @todo 1.14 stack.getMetadata()*/));
                if (itemCount != null) {
                    int oldVersion = itemCount.version();
                    if (oldVersion == tracker.getVersion()) {
                        cachedCount = itemCount.count();
                    }
                }
            }
            if (cachedCount != null) {
                cnt += cachedCount;
            } else {
                final int[] cc = {0};
                InventoryTools.getItems(te, s -> isItemEqual(stack, s))
                        .forEach(s -> cc[0] += s.getCount());
                if (te instanceof IInventoryTracker tracker) {
                    cachedCounts.put(new CachedItemKey(te.getBlockPos(), stack.getItem(), 0 /* @todc 1.14 meta */), new CachedItemCount(tracker.getVersion(), cc[0]));
                }
                cnt += cc[0];
            }
            if (maxneeded != null && cnt >= maxneeded) {
                break;
            }
        }

        return cnt;
    }

    public static boolean isItemEqual(ItemStack thisItem, ItemStack other) {
        if (other.isEmpty()) {
            return false;
        }
        return ItemStack.isSameItem(thisItem, other);
    }


    public Set<BlockPos> performSearch(String search) {

        Predicate<ItemStack> matcher = getMatcher(search);

        Set<BlockPos> output = new HashSet<>();
        inventories.stream()
                .filter(this::canAccessInventory)
                .map(level::getBlockEntity)
                .filter(te -> te != null && !(te instanceof StorageScannerTileEntity))
                .forEach(te -> InventoryTools.getItems(te, matcher).forEach(s -> output.add(te.getBlockPos())));
        return output;
    }

    public static Predicate<ItemStack> getMatcher(String search) {
        Predicate<ItemStack> matcher = null;
        search = search.toLowerCase();

        String[] splitted = StringUtils.split(search);
        for (String split : splitted) {
            if (matcher == null) {
                matcher = makeSearchPredicate(split);
            } else {
                matcher = matcher.and(makeSearchPredicate(split));
            }
        }
        if (matcher == null) {
            matcher = s -> true;
        }
        return matcher;
    }

    private static Predicate<ItemStack> makeSearchPredicate(String split) {
        if (split.startsWith("@")) {
            return s -> Tools.getModid(s).toLowerCase().startsWith(split.substring(1));
        } else {
            return s -> s.getHoverName().getString() /* was getFormattedText() */.toLowerCase().contains(split);
        }
    }

    public int getRadius() {
        return getData(StorageScannerModule.STORAGE_SCANNER_DATA).radius();
    }

    public void setRadius(int v) {
        StorageScannerData data = getData(StorageScannerModule.STORAGE_SCANNER_DATA);
        data = data.withRadius(v);
        if (StorageScannerConfiguration.xnetRequired.get() && RFToolsStorage.setup.xnet) {
            data = data.withRadius(0);
        }
        setData(StorageScannerModule.STORAGE_SCANNER_DATA, data);
    }

    public boolean isOpenWideView() {
        return getData(StorageScannerModule.STORAGE_SCANNER_DATA).wideview();
    }

    public void setOpenWideView(boolean openWideView) {
        StorageScannerData data = getData(StorageScannerModule.STORAGE_SCANNER_DATA);
        setData(StorageScannerModule.STORAGE_SCANNER_DATA, data.withWideView(openWideView));
    }

    public boolean isExportToCurrent() {
        return getData(StorageScannerModule.STORAGE_SCANNER_DATA).exportC();
    }

    public void setExportToCurrent(boolean exportToCurrent) {
        StorageScannerData data = getData(StorageScannerModule.STORAGE_SCANNER_DATA);
        setData(StorageScannerModule.STORAGE_SCANNER_DATA, data.withExportC(exportToCurrent));
    }

    private void toggleExportRoutable() {
        StorageScannerData data = getData(StorageScannerModule.STORAGE_SCANNER_DATA);
        setData(StorageScannerModule.STORAGE_SCANNER_DATA, data.withExportC(data.exportC()));
        setChanged();
    }

    public boolean isRoutable(BlockPos p) {
        return routable.contains(p);
    }

    public boolean isValid(BlockPos p) {
        if (xnetAccess.containsKey(p)) {
            return true;
        }
        return !inventoriesFromXNet.contains(p);
    }

    public boolean isOutputFromGui(BlockPos p) {
        InventoryAccessSettings settings = xnetAccess.get(p);
        if (settings != null) {
            return !settings.isBlockOutputGui();
        }
        return !inventoriesFromXNet.contains(p);
    }

    public boolean isOutputFromScreen(BlockPos p) {
        InventoryAccessSettings settings = xnetAccess.get(p);
        if (settings != null) {
            return !settings.isBlockOutputScreen();
        }
        return !inventoriesFromXNet.contains(p);
    }

    public boolean isOutputFromAuto(BlockPos p) {
        InventoryAccessSettings settings = xnetAccess.get(p);
        if (settings != null) {
            return !settings.isBlockOutputAuto();
        }
        return !inventoriesFromXNet.contains(p);
    }

    public Predicate<ItemStack> getInputMatcher(BlockPos p) {
        InventoryAccessSettings settings = xnetAccess.get(p);
        if (settings != null) {
            return settings.getMatcher();
        }
        return stack -> true;
    }

    public boolean isInputFromGui(BlockPos p) {
        InventoryAccessSettings settings = xnetAccess.get(p);
        if (settings != null) {
            return !settings.isBlockInputGui();
        }
        return !inventoriesFromXNet.contains(p);
    }

    public boolean isInputFromScreen(BlockPos p) {
        InventoryAccessSettings settings = xnetAccess.get(p);
        if (settings != null) {
            return !settings.isBlockInputScreen();
        }
        return !inventoriesFromXNet.contains(p);
    }

    public boolean isInputFromAuto(BlockPos p) {
        InventoryAccessSettings settings = xnetAccess.get(p);
        if (settings != null) {
            return !settings.isBlockInputAuto();
        }
        return !inventoriesFromXNet.contains(p);
    }

    public void toggleRoutable(BlockPos p) {
        if (routable.contains(p)) {
            routable.remove(p);
        } else {
            routable.add(p);
        }
        setChanged();
    }

    public void register(Map<BlockPos, InventoryAccessSettings> access) {
        xnetAccess = access;
        xnetDelay = XNETDELAY;
    }

    private void moveUp(int index) {
        if (index <= 0) {
            return;
        }
        if (index >= inventories.size()) {
            return;
        }
        BlockPos p1 = inventories.get(index - 1);
        BlockPos p2 = inventories.get(index);
        inventories.set(index - 1, p2);
        inventories.set(index, p1);
        setChanged();
    }

    private void moveTop(int index) {
        if (index <= 0) {
            return;
        }
        if (index >= inventories.size()) {
            return;
        }
        BlockPos p = inventories.get(index);
        inventories.remove(index);
        inventories.add(0, p);
        setChanged();
    }

    private void moveDown(int index) {
        if (index < 0) {
            return;
        }
        if (index >= inventories.size() - 1) {
            return;
        }
        BlockPos p1 = inventories.get(index);
        BlockPos p2 = inventories.get(index + 1);
        inventories.set(index, p2);
        inventories.set(index + 1, p1);
        setChanged();
    }

    private void moveBottom(int index) {
        if (index < 0) {
            return;
        }
        if (index >= inventories.size() - 1) {
            return;
        }
        BlockPos p = inventories.get(index);
        inventories.remove(index);
        inventories.add(p);
        setChanged();
    }

    private void removeInventory(int index) {
        if (index < 0) {
            return;
        }
        if (index >= inventories.size()) {
            return;
        }
        BlockPos p = inventories.get(index);
        if (inventoriesFromXNet.contains(p)) {
            // Cannot remove inventories from xnet
            return;
        }
        BlockPos removed = inventories.remove(index);
        if (craftingInventories != null) {
            craftingInventories.remove(removed);
        }
        setChanged();
    }

    private boolean canAccessInventory(BlockPos pos) {
        return isValid(pos) && LevelTools.isLoaded(level, pos) && canPlayerAccess(lazyPlayer.get(), pos);
    }

    private boolean canRequestFrom(BlockPos pos) {
        return ALL_STARRED.equals(pos) || (inventories.contains(pos) && isOutputFromGui(pos) && canAccessInventory(pos));
    }

    private boolean canPlayerAccess(Player fakePlayer, BlockPos p) {
        if (StorageScannerConfiguration.scannerNoRestrictions.get()) {
            return true;
        }
        return level.getBlockState(p).canEntityDestroy(level, p, fakePlayer);
    }

    @Override
    public void clearCachedCounts() {
        cachedCounts.clear();
    }

    public Stream<BlockPos> findInventories() {
        StorageScannerData data = getData(StorageScannerModule.STORAGE_SCANNER_DATA);
        if (RFToolsStorage.setup.xnet && StorageScannerConfiguration.xnetRequired.get()) {
            data = data.withRadius(0);
            setData(StorageScannerModule.STORAGE_SCANNER_DATA, data);
        }
        int radius = data.radius();

        // Clear the caches
        cachedCounts.clear();
        inventoriesFromXNet.clear();

        // First remove all inventories that are either out of range or no longer an inventory:
        List<BlockPos> old = inventories;
        Set<BlockPos> oldAdded = new HashSet<>();
        Set<BlockPos> seenPositions = new HashSet<>();
        inventories = new ArrayList<>();
        craftingInventories = new ArrayList<>();

        Player fakePlayer = lazyPlayer.get();

        for (BlockPos p : old) {
            if (xnetAccess.containsKey(p) || inRange(p)) {
                BlockEntity te = level.getBlockEntity(p);
                if (te != null && !(te instanceof StorageScannerTileEntity)) {
                    if (canPlayerAccess(fakePlayer, p)) {
                        if (te instanceof CraftingManagerTileEntity) {
                            if (seenPositions.add(p)) {
                                inventories.add(p);
                                craftingInventories.add(p);
                                oldAdded.add(p);
                            }
                        } else {
                            ResourceHandler<ItemResource> h = CapabilityTools.itemHandler(te.getLevel().getCapability(Capabilities.Item.BLOCK, te.getBlockPos(), null));
                            if (h != null) {
                                if (seenPositions.add(p)) {
                                    inventories.add(p);
                                    oldAdded.add(p);
                                }
                            }
                        }
                    }
                }
            }
        }

        // Now append all inventories that are new.
        for (int x = getBlockPos().getX() - radius; x <= getBlockPos().getX() + radius; x++) {
            for (int z = getBlockPos().getZ() - radius; z <= getBlockPos().getZ() + radius; z++) {
                for (int y = getBlockPos().getY() - radius; y <= getBlockPos().getY() + radius; y++) {
                    BlockPos p = new BlockPos(x, y, z);
                    inventoryAddNew(oldAdded, seenPositions, p);
                }
            }
        }
        // @todo xnet support for crafting manager
        for (BlockPos p : xnetAccess.keySet()) {
            inventoryAddNew(oldAdded, seenPositions, p);
            inventoriesFromXNet.add(p);
        }

        return getAllInventories();
    }

    public List<BlockPos> getCraftingInventories() {
        if (craftingInventories == null) {
            craftingInventories = new ArrayList<>();
            getAllInventories().forEach(pos -> {
                if (level.getBlockEntity(pos) instanceof CraftingManagerTileEntity) {
                    craftingInventories.add(pos);
                }
            });
        }
        return craftingInventories;
    }

    public Stream<BlockPos> getAllInventories() {
        return inventories.stream()
                .filter(this::isValid);
    }

    private void inventoryAddNew(Set<BlockPos> oldAdded,
                                 Set<BlockPos> seenPositions, BlockPos p) {
        if (!oldAdded.contains(p)) {
            BlockEntity te = level.getBlockEntity(p);
            if (canPlayerAccess(lazyPlayer.get(), p)) {
                if (te != null && !(te instanceof StorageScannerTileEntity)) {
                    if (te instanceof CraftingManagerTileEntity) {
                        if (seenPositions.add(p)) {
                            inventories.add(p);
                            craftingInventories.add(p);
                        }
                    } else if (!inventories.contains(p)) {
                        ResourceHandler<ItemResource> h = CapabilityTools.itemHandler(te.getLevel().getCapability(Capabilities.Item.BLOCK, p, null));
                        if (h != null) {
                            if (seenPositions.add(p)) {
                                inventories.add(p);
                            }
                        };
                    }
                }
            }
        }
    }

    private boolean inRange(BlockPos p) {
        int radius = getRadius();
        return p.getX() >= getBlockPos().getX() - radius && p.getX() <= getBlockPos().getX() + radius && p.getY() >= getBlockPos().getY() - radius && p.getY() <= getBlockPos().getY() + radius && p.getZ() >= getBlockPos().getZ() - radius && p.getZ() <= getBlockPos().getZ() + radius;
    }


    @Override
    public ItemStack requestItem(Predicate<ItemStack> matcher, boolean simulate, int amount, boolean doRoutable) {
        if (getStoredPower() < StorageScannerConfiguration.rfPerRequest.get()) {
            return ItemStack.EMPTY;
        }
        Player fakePlayer = lazyPlayer.get();
        return inventories.stream()
                .filter(p -> isOutputFromAuto(p) && ((!doRoutable) || isRoutable(p)))
                .filter(p -> !(level.getBlockEntity(p) instanceof CraftingManagerTileEntity))
                .filter(p -> canPlayerAccess(fakePlayer, p))
                .map(this::getItemHandlerAt)
                .map(h -> {
                    if (h != null) {
                        for (int i = 0; i < h.size(); i++) {
                            ItemStack itemStack = ItemUtil.getStack(h, i);
                            if (matcher.test(itemStack)) {
                                ItemStack received = InventoryTools.extractItem(h, i, amount, simulate);
                                if (!received.isEmpty()) {
                                    return received.copy();
                                }
                            }
                        }
                    }
                    return ItemStack.EMPTY;
                })
                .filter(stack -> !stack.isEmpty())
                .findFirst()
                .orElse(ItemStack.EMPTY);
    }

    @Override
    public ItemStack requestItem(ItemStack match, int amount, boolean doRoutable) {
        if (match.isEmpty()) {
            return ItemStack.EMPTY;
        }
        if (getStoredPower() < StorageScannerConfiguration.rfPerRequest.get()) {
            return ItemStack.EMPTY;
        }

        final ItemStack[] result = {ItemStack.EMPTY};
        final int[] cnt = {Math.min(match.getMaxStackSize(), amount)};
        Player fakePlayer = lazyPlayer.get();
        inventories.stream()
                .filter(p -> isOutputFromAuto(p) && (!doRoutable) || isRoutable(p))
                .filter(p -> !(level.getBlockEntity(p) instanceof CraftingManagerTileEntity))
                .filter(p -> canPlayerAccess(fakePlayer, p))
                .map(this::getItemHandlerAt)
                .allMatch(h -> {
                    if (h != null) {
                        for (int i = 0; i < h.size(); i++) {
                            ItemStack itemStack = ItemUtil.getStack(h, i);
                            if (isItemEqual(match, itemStack)) {
                                ItemStack received = InventoryTools.extractItem(h, i, cnt[0], false);
                                if (!received.isEmpty()) {
                                    if (result[0].isEmpty()) {
                                        result[0] = received;
                                    } else {
                                        result[0].grow(received.getCount());
                                    }
                                    cnt[0] -= received.getCount();
                                }
                            }
                        }
                    };
                    return cnt[0] > 0;
                });
        if (!result[0].isEmpty()) {
            consumeEnergy(StorageScannerConfiguration.rfPerRequest.get());
        }
        return result[0];
    }

    @Nullable
    private ResourceHandler<ItemResource> getItemHandlerAt(BlockPos p) {
        if (!LevelTools.isLoaded(level, p)) {
            return null;
        }
        BlockEntity te = level.getBlockEntity(p);
        if (te == null || te instanceof StorageScannerTileEntity) {
            return null;
        }
        return getItemHandlerAt(te, null);
    }

    // @todo move to McJtyLib
    @Nullable
    private static ResourceHandler<ItemResource> getItemHandlerAt(@Nullable BlockEntity te, Direction intSide) {
        if (te != null) {
            return CapabilityTools.itemHandler(te.getLevel().getCapability(Capabilities.Item.BLOCK, te.getBlockPos(), intSide));
        } else {
            return null;
        }
    }

    @Override
    public int insertItem(ItemStack stack) {
        ItemStack s = insertItem(stack, false);
        return s.getCount();
    }

    @Override
    public ItemStack insertItem(ItemStack stack, boolean simulate) {
        if (getStoredPower() < StorageScannerConfiguration.rfPerInsert.get()) {
            return stack;
        }

        ItemStack result = insertInternal(stack, simulate);

        consumeEnergy(StorageScannerConfiguration.rfPerInsert.get());
        return result;
    }

    /// Insert an item without using power
    public ItemStack insertInternal(ItemStack stack, boolean simulate) {
        final ItemStack[] toInsert = {stack.copy()};

        Player fakePlayer = lazyPlayer.get();
        Iterator<ResourceHandler<ItemResource>> iterator = inventories.stream()
                .filter(p -> isInputFromAuto(p) && (!p.equals(getBlockPos()) && isRoutable(p) && getInputMatcher(p).test(stack)))
                .filter(p -> !(level.getBlockEntity(p) instanceof CraftingManagerTileEntity))
                .filter(p -> canPlayerAccess(fakePlayer, p))
                .map(this::getItemHandlerAt)
                .filter(Objects::nonNull)
                .iterator();

        while (!toInsert[0].isEmpty() && iterator.hasNext()) {
            ResourceHandler<ItemResource> handler = iterator.next();
            if (handler != null) {
                toInsert[0] = InventoryTools.insertItem(handler, toInsert[0], simulate);
            };
        }
        return toInsert[0];
    }

    private ItemStack requestStackFromInv(BlockPos invPos, ItemStack requested, Integer[] todo, ItemStack outSlot) {
        BlockEntity tileEntity = level.getBlockEntity(invPos);
        if (tileEntity == null || tileEntity instanceof StorageScannerTileEntity) {
            return outSlot;
        }

        int size = InventoryTools.getInventorySize(tileEntity);

        for (int i = 0; i < size; i++) {
            ItemStack stack = ItemStackTools.getStack(tileEntity, i);
            if (ItemStack.isSameItemSameComponents(requested, stack)) {
                ItemStack extracted = ItemStackTools.extractItem(tileEntity, i, todo[0]);
                todo[0] -= extracted.getCount();
                if (outSlot.isEmpty()) {
                    outSlot = extracted;
                } else {
                    outSlot.grow(extracted.getCount());
                }
                if (todo[0] == 0) {
                    break;
                }
            }
        }
        return outSlot;
    }

    /**
     * Called from the crafting manager. There are three possible results:
     * - Returns null: the ingredients are not available and there are no crafters able to make them
     * - Returns empty list: the ingredients are not available but there are crafters that are able to make
     * them and requestCraft consumers will be fired for all missing items
     * - Returns a list of itemstacks as extracted from the storage scanner. The craft can go on
     * <p>
     * If the extract is true the requested items are actually extracted in case they are available. Otherwise
     * nothing happens (and an empty list will be returned or null)
     */
    @Nullable
    public List<ItemStack> requestIngredients(List<Optional<Ingredient>> ingredients, Consumer<Ingredient> missingIngredientConsumer, boolean extract) {
        List<Ingredient> missing = new ArrayList<>();
        for (var entry : ingredients) {
            if (entry.isPresent() && requestItem(entry.get(), true, 1, true).isEmpty()) {
                missing.add(entry.get());
            }
        }
        if (missing.isEmpty()) {
            // Nothing is missing. Really extract
            if (extract) {
                List<ItemStack> stacks = new ArrayList<>();
                for (var ingredient : ingredients) {
                    stacks.add(ingredient.map(value -> requestItem(value, false, 1, true)).orElse(ItemStack.EMPTY));
                }
                return stacks;
            } else {
                return Collections.emptyList();
            }
        } else {
            // There are missing items. Check if there are recipes for them
            for (Ingredient ingredient : missing) {
                if (getAllInventories().noneMatch(p -> {
                    BlockEntity te = level.getBlockEntity(p);
                    if (te instanceof CraftingManagerTileEntity craftingManager) {
                        if (craftingManager.canCraft(ingredient)) {
                            // The crafting manager can craft this item
                            missingIngredientConsumer.accept(ingredient);
                            return true;
                        }
                    }
                    return false;
                })) {
                    return null;    // No recipe exists for this ingredient
                }
            }
            // All ingredients are there or have recipes
            return Collections.emptyList();
        }
    }


    // Meant to be used from the gui
    public void requestCraft(BlockPos invPos, ItemStack requested, int amount, Player player) {
        if (!canRequestFrom(invPos)) {
            return;
        }
        int rf = StorageScannerConfiguration.rfPerRequest.get();
        if (amount >= 0) {
            rf /= 10;       // Less RF usage for requesting less items
        }
        if (amount == -1) {
            amount = requested.getMaxStackSize();
        }
        if (getStoredPower() < rf) {
            return;
        }

        craftingSystem.requestCraft(requested, amount);
    }

    // Meant to be used from the gui
    public void requestStack(BlockPos invPos, ItemStack requested, int amount, Player player) {
        if (!canRequestFrom(invPos)) {
            return;
        }
        int rf = StorageScannerConfiguration.rfPerRequest.get();
        if (amount >= 0) {
            rf /= 10;       // Less RF usage for requesting less items
        }
        if (amount == -1) {
            amount = requested.getMaxStackSize();
        }
        if (getStoredPower() < rf) {
            return;
        }

        Integer[] todo = new Integer[]{amount};

        int finalAmount = amount;
        int finalRf = rf;

        ItemStack outSlot = items.getStackInSlot(StorageScannerContainer.SLOT_OUT);
        if (!outSlot.isEmpty()) {
            // Check if the items are the same and there is room
            if (!ItemStack.isSameItemSameComponents(outSlot, requested)) {
                return;
            }
            if (outSlot.getCount() >= requested.getMaxStackSize()) {
                return;
            }
            todo[0] = Math.min(todo[0], requested.getMaxStackSize() - outSlot.getCount());
        }

        if (ALL_STARRED.equals(invPos)) {
            Iterator<BlockPos> iterator = inventories.stream()
                    .filter(p -> isOutputFromGui(p) && isRoutable(p))
                    .filter(this::canAccessInventory)
                    .filter(p -> !(level.getBlockEntity(p) instanceof CraftingManagerTileEntity))
                    .iterator();
            while (iterator.hasNext()) {
                BlockPos blockPos = iterator.next();
                outSlot = requestStackFromInv(blockPos, requested, todo, outSlot);
                if (todo[0] == 0) {
                    break;
                }

            }
        } else {
            outSlot = requestStackFromInv(invPos, requested, todo, outSlot);
        }

        if (todo[0] == finalAmount) {
            // Nothing happened
            return;
        }

        consumeEnergy(finalRf);
        items.setStackInSlot(StorageScannerContainer.SLOT_OUT, outSlot);

        if (StorageScannerConfiguration.requestStraightToInventory.get()) {
            if (player.getInventory().add(outSlot)) {
                items.setStackInSlot(StorageScannerContainer.SLOT_OUT, ItemStack.EMPTY);
            }
        }
    }

    private void addItemStack(List<ItemStack> stacks, Set<Item> foundItems, ItemStack stack) {
        if (stack.isEmpty()) {
            return;
        }
        if (foundItems.contains(stack.getItem())) {
            for (ItemStack s : stacks) {
                if (ItemStack.isSameItemSameComponents(s, stack)) {
                    s.grow(stack.getCount());
                    return;
                }
            }
        }
        // If we come here we need to append a new stack
        stacks.add(stack.copy());
        foundItems.add(stack.getItem());
    }


    public void getInventoryForBlock(BlockPos cpos, List<ItemStack> stacks, List<ItemStack> craftable) {
        Set<Item> foundItems = new HashSet<>();

        if (!ALL_STARRED.equals(cpos) && (!inventories.contains(cpos) || !canAccessInventory(cpos))) {
            return;
        }
        lastSelectedInventory = cpos;

        if (ALL_STARRED.equals(cpos)) {
            // Get all starred inventories
            for (BlockPos blockPos : inventories) {
                if (routable.contains(blockPos) && canAccessInventory(blockPos)) {
                    addItemsFromInventory(blockPos, foundItems, stacks, craftable);
                }
            }
        } else {
            addItemsFromInventory(cpos, foundItems, stacks, craftable);
        }
    }

    private void addItemsFromInventory(BlockPos cpos, Set<Item> foundItems, List<ItemStack> stacks, List<ItemStack> craftable) {
        BlockEntity tileEntity = level.getBlockEntity(cpos);
        if (tileEntity instanceof CraftingManagerTileEntity) {
            for (ItemStack stack : ((CraftingManagerTileEntity) tileEntity).getCraftables()) {
                addItemStack(craftable, foundItems, stack);
            }
        } else {
            ResourceHandler<ItemResource> h = getItemHandlerAt(tileEntity, null);
            if (h != null) {
                for (int i = 0; i < h.size(); i++) {
                    addItemStack(stacks, foundItems, ItemUtil.getStack(h, i));
                }
            }
        }
    }

    public SortingMode getSortMode() {
        return getData(StorageScannerModule.STORAGE_SCANNER_DATA).sortingMode();
    }

    public void setSortMode(SortingMode sortMode) {
        StorageScannerData data = getData(StorageScannerModule.STORAGE_SCANNER_DATA);
        data = data.withSortingMode(sortMode);
        setData(StorageScannerModule.STORAGE_SCANNER_DATA, data);
    }

    @Override
    protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        craftingSystem.read(input.read("CS", CompoundTag.CODEC).orElseGet(CompoundTag::new));
        energyStorage.setEnergy(input.getLongOr("energy", 0L));
        infusable.setInfused(input.getIntOr("infusable", 0));
        craftingGrid.readFromNBT(input.read("grid", CompoundTag.CODEC).orElseGet(CompoundTag::new), input.lookup());
        readPositions(input, "inventories", inventories);
        readPositions(input, "routable", routable);
        readPositions(input, "fromxnet", inventoriesFromXNet);
        craftingInventories = null;
    }

    private static void readPositions(ValueInput input, String key, Collection<BlockPos> positions) {
        positions.clear();
        for (CompoundTag tag : input.listOrEmpty(key, CompoundTag.CODEC)) {
            positions.add(BlockPosTools.read(tag, "c"));
        }
    }

    @Override
    public void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        output.store("CS", CompoundTag.CODEC, craftingSystem.write());
        output.putLong("energy", energyStorage.getEnergy());
        output.putInt("infusable", infusable.getInfused());
        output.store("grid", CompoundTag.CODEC, craftingGrid.writeToNBT(level.registryAccess()));
        writePositions(output, "inventories", inventories);
        writePositions(output, "routable", routable);
        writePositions(output, "fromxnet", inventoriesFromXNet);
    }

    private static void writePositions(ValueOutput output, String key, Collection<BlockPos> positions) {
        var list = output.list(key, CompoundTag.CODEC);
        for (BlockPos pos : positions) {
            list.add(BlockPosTools.write(pos));
        }
    }

    @Override
    protected void applyImplicitComponents(DataComponentGetter input) {
        super.applyImplicitComponents(input);
        energyStorage.applyImplicitComponents(input.get(ITEM_ENERGY));
        infusable.applyImplicitComponents(input.get(ITEM_INFUSABLE));
        var data = input.get(StorageScannerModule.ITEM_STORAGE_SCANNER_DATA);
        if (data != null) {
            setData(StorageScannerModule.STORAGE_SCANNER_DATA, data);
        }
        var cdata = input.get(StorageScannerModule.ITEM_CRAFTING_GRID_DATA);
        if (cdata != null) {
            craftingGrid.set(cdata);
        }
    }

    @Override
    protected void collectImplicitComponents(DataComponentMap.Builder builder) {
        super.collectImplicitComponents(builder);
        builder.set(StorageScannerModule.ITEM_STORAGE_SCANNER_DATA, getData(StorageScannerModule.STORAGE_SCANNER_DATA));
        builder.set(StorageScannerModule.ITEM_CRAFTING_GRID_DATA, craftingGrid);
        energyStorage.collectImplicitComponents(builder);
        infusable.collectImplicitComponents(builder);
    }

    @ServerCommand
    public static final Command<?> CMD_CLEARGRID = Command.<StorageScannerTileEntity>create("clearGrid", (te, player, params) -> te.clearGrid());

    private void clearGrid() {
        CraftingGridInventory inventory = craftingGrid.getCraftingGridInventory();
        for (int i = 0; i < inventory.getSlots(); i++) {
            inventory.setStackInSlot(i, ItemStack.EMPTY);
        }
        setChanged();
    }

    @ServerCommand
    public static final Command<?> CMD_UP = Command.<StorageScannerTileEntity>create("scanner.up",
            (te, player, params) -> te.moveUp(params.get(PARAM_INDEX)));
    @ServerCommand
    public static final Command<?> CMD_TOP = Command.<StorageScannerTileEntity>create("scanner.top",
            (te, player, params) -> te.moveTop(params.get(PARAM_INDEX)));
    @ServerCommand
    public static final Command<?> CMD_DOWN = Command.<StorageScannerTileEntity>create("scanner.down",
            (te, player, params) -> te.moveDown(params.get(PARAM_INDEX)));
    @ServerCommand
    public static final Command<?> CMD_BOTTOM = Command.<StorageScannerTileEntity>create("scanner.bottom",
            (te, player, params) -> te.moveBottom(params.get(PARAM_INDEX)));
    @ServerCommand
    public static final Command<?> CMD_REMOVE = Command.<StorageScannerTileEntity>create("scanner.remove",
            (te, player, params) -> te.removeInventory(params.get(PARAM_INDEX)));
    @ServerCommand
    public static final Command<?> CMD_TOGGLEROUTABLE = Command.<StorageScannerTileEntity>create("scanner.toggleRoutable",
            (te, player, params) -> te.toggleRoutable(params.get(PARAM_POS)));
    @ServerCommand
    public static final Command<?> CMD_SETVIEW = Command.<StorageScannerTileEntity>create("scanner.setView",
            (te, player, params) -> te.setOpenWideView(params.get(PARAM_VIEW)));

    public static final Key<Long> PARAM_ENERGY = new Key<>("energy", Type.LONG);
    public static final Key<Boolean> PARAM_EXPORT = new Key<>("export", Type.BOOLEAN);
    @ServerCommand
    public static final ResultCommand<?> CMD_SCANNER_INFO = ResultCommand.<StorageScannerTileEntity>create("getScannerInfo",
            (te, player, params) -> TypedMap.builder()
                    .put(PARAM_ENERGY, te.getStoredPower())
                    .put(PARAM_EXPORT, te.isExportToCurrent())
                    .build(),
            (te, player, params) -> {
                te.rfReceived = params.get(PARAM_ENERGY);
                te.exportToCurrentReceived = params.get(PARAM_EXPORT);
            });

    /**
     * Return true if this is a dummy TE. i.e. this happens only when accessing a
     * storage scanner in a tablet on the client side.
     */
    public boolean isDummy() {
        return dummyType != null;
    }

    @Override
    public ResourceKey<Level> getDimension() {
        if (dummyType != null) {
            return dummyType;
        }
        return super.getDimension();
    }

    /**
     * This is used client side only for the GUI.
     * Return the position of the crafting grid container. This
     * is either the position of this tile entity (in case we are just looking
     * directly at the storage scanner), the position of a 'watching' tile
     * entity (in case we are a dummy for the storage terminal) or else null
     * in case we're using a handheld item.
     */
    public BlockPos getCraftingGridContainerPos() {
        return getBlockPos();
    }

    /**
     * This is used client side only for the GUI.
     * Get the real crafting grid provider
     */
    public CraftingGridProvider getCraftingGridProvider() {
        return this;
    }

    /**
     * This is used client side only for the GUI.
     * Return the position of the actual storage scanner
     */
    public BlockPos getStorageScannerPos() {
        return getBlockPos();
    }

    public CraftingSystem getCraftingSystem() {
        return craftingSystem;
    }

    public IInformationScreenInfo getInfoScreenInfo() {
        return infoScreenInfo.get();
    }

    @Nonnull
    private IInformationScreenInfo createScreenInfo() {
        return new StorageScannerInformationScreenInfo(this);
    }
}
