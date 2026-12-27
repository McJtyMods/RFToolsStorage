package mcjty.rftoolsstorage.craftinggrid;

import mcjty.lib.container.GenericContainer;
import mcjty.lib.tileentity.GenericTileEntity;
import mcjty.lib.varia.LevelTools;
import mcjty.rftoolsstorage.modules.modularstorage.blocks.ModularStorageContainer;
import mcjty.rftoolsstorage.modules.modularstorage.blocks.ModularStorageTileEntity;
import mcjty.rftoolsstorage.modules.scanner.blocks.RemoteStorageScannerContainer;
import mcjty.rftoolsstorage.modules.scanner.blocks.StorageScannerContainer;
import mcjty.rftoolsstorage.modules.scanner.blocks.StorageScannerTileEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;

import javax.annotation.Nullable;

public final class StorageMenuAccess {

    private StorageMenuAccess() {
    }

    // Only the server's open menu can select the target, including across dimensions.
    @Nullable
    public static GenericTileEntity openGrid(Player player, BlockPos pos) {
        if (!(player instanceof ServerPlayer) || player.isSpectator()
                || !(player.containerMenu instanceof GenericContainer menu) || pos == null || !pos.equals(menu.getPos())) {
            return null;
        }
        GenericTileEntity tile = menu.getTe();
        if (!(menu instanceof ModularStorageContainer && tile instanceof ModularStorageTileEntity)
                && !(menu instanceof StorageScannerContainer && tile instanceof StorageScannerTileEntity)) {
            return null;
        }
        Level level = tile.getLevel();
        if (!tile.getBlockPos().equals(pos) || !LevelTools.isLoaded(level, pos)
                || (level != player.level() && !(menu instanceof RemoteStorageScannerContainer))
                || !menu.stillValid(player) || level.getBlockEntity(pos) != tile) {
            return null;
        }
        return tile;
    }

    @Nullable
    public static CraftingGridProvider openGrid(Player player, BlockPos pos, ResourceKey<Level> dimension) {
        GenericTileEntity tile = openGrid(player, pos);
        return tile instanceof CraftingGridProvider provider && tile.getDimension().equals(dimension) ? provider : null;
    }

    @Nullable
    public static StorageScannerTileEntity openScanner(Player player, BlockPos pos, ResourceKey<Level> dimension) {
        return openGrid(player, pos, dimension) instanceof StorageScannerTileEntity scanner ? scanner : null;
    }
}
