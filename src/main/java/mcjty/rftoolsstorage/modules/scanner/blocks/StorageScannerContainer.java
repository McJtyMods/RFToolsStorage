package mcjty.rftoolsstorage.modules.scanner.blocks;

import mcjty.lib.container.ContainerFactory;
import mcjty.lib.container.GenericContainer;
import mcjty.lib.varia.ModuleTools;
import mcjty.rftoolsbase.modules.tablet.items.TabletItem;
import mcjty.rftoolsstorage.craftinggrid.CraftingGridInventory;
import mcjty.rftoolsstorage.modules.scanner.StorageScannerModule;
import mcjty.rftoolsstorage.modules.scanner.items.StorageControlModuleItem;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.core.BlockPos;
import net.neoforged.neoforge.common.util.Lazy;
import net.neoforged.neoforge.transfer.ResourceHandler;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.neoforge.transfer.item.PlayerInventoryWrapper;
import javax.annotation.Nonnull;

import static mcjty.lib.container.ContainerFactory.CONTAINER_CONTAINER;
import static mcjty.lib.container.SlotDefinition.*;

public class StorageScannerContainer extends GenericContainer {

    public static final String CONTAINER_GRID = "grid";

    public static final int SLOT_IN = 0;            // This slot is input for the user interface
    public static final int SLOT_OUT = 1;
    public static final int SLOT_IN_AUTO = 2;       // This slot is not shown in the user interface but is for automation
    public static final int SLOT_PLAYERINV = 2;

    public static final int SLOTS = 3;

    public static final Lazy<ContainerFactory> CONTAINER_FACTORY = Lazy.of(() -> new ContainerFactory(SLOTS)    // 1 extra slot for automation is at index 2
            .slot(generic().in(), SLOT_IN, 28, 220)
            .slot(generic().out(), SLOT_OUT, 55, 220)
            .playerSlots(86, 162)
            .box(ghost(), CONTAINER_GRID, CraftingGridInventory.SLOT_GHOSTINPUT, CraftingGridInventory.GRID_XOFFSET, CraftingGridInventory.GRID_YOFFSET, 3, 3)
            .range(ghostOut(), CONTAINER_GRID, CraftingGridInventory.SLOT_GHOSTOUTPUT, CraftingGridInventory.GRID_XOFFSET, CraftingGridInventory.GRID_YOFFSET + 58, 1, 18));

    public void clearGrid() {
        var inventory = ((StorageScannerTileEntity) getBe()).getCraftingGrid().getCraftingGridInventory();
        for (int i = 0 ; i < inventory.getSlots() ; i++) {
            inventory.setStackInSlot(i, ItemStack.EMPTY);
        }
    }

    protected StorageScannerContainer(MenuType<? extends StorageScannerContainer> type, int id, BlockPos pos, StorageScannerTileEntity tileEntity, @Nonnull Player player) {
        super(type, id, CONTAINER_FACTORY.get(), pos, tileEntity, player);
    }

    public static StorageScannerContainer create(int id, BlockPos pos, StorageScannerTileEntity tileEntity, @Nonnull Player player) {
        return new StorageScannerContainer(StorageScannerModule.CONTAINER_STORAGE_SCANNER.get(), id, pos, tileEntity, player);
    }

    public static RemoteStorageScannerContainer createRemote(int id, BlockPos pos, StorageScannerTileEntity tileEntity, @Nonnull Player player) {
        return new RemoteStorageScannerContainer(StorageScannerModule.CONTAINER_STORAGE_SCANNER_REMOTE.get(), id, pos, tileEntity, player);
    }

    protected boolean isRemoteContainer() {
        return false;
    }

    @Override
    public boolean stillValid(@Nonnull Player player) {
        if (!isRemoteContainer()) {
            return super.stillValid(player);
        }
        // The client uses a dummy scanner. Verify the active tablet module on the server.
        if (player.level().isClientSide()) {
            return true;
        }
        return getBe() instanceof StorageScannerTileEntity scanner && !scanner.isRemoved()
                && (isLinked(player.getMainHandItem(), scanner) || isLinked(player.getOffhandItem(), scanner));
    }

    private static boolean isLinked(ItemStack tablet, StorageScannerTileEntity scanner) {
        if (!(tablet.getItem() instanceof TabletItem)) {
            return false;
        }
        ItemStack module = TabletItem.getContainingItem(tablet, TabletItem.getCurrentSlot(tablet));
        return module.getItem() instanceof StorageControlModuleItem && ModuleTools.hasModuleTarget(module)
                && scanner.getBlockPos().equals(ModuleTools.getPositionFromModule(module))
                && scanner.getDimension().equals(ModuleTools.getDimensionFromModule(module));
    }

    @Override
    public void setupInventories(ResourceHandler<ItemResource> itemHandler, Inventory inventory) {
        addInventory(ContainerFactory.CONTAINER_CONTAINER, itemHandler);
        addInventory(ContainerFactory.CONTAINER_PLAYER, PlayerInventoryWrapper.of(inventory.player));
        addInventory(CONTAINER_GRID, ((StorageScannerTileEntity) be).getCraftingGrid().getCraftingGridInventory());
        generateSlots(inventory.player);
    }

    @Override
    public void broadcastChanges() {
        StorageScannerTileEntity tile = (StorageScannerTileEntity) getBe();
        tile.getCraftingGrid().updateResult(tile.getLevel());
        super.broadcastChanges();
    }

}
