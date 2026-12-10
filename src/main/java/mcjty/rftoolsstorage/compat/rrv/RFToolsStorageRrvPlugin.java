package mcjty.rftoolsstorage.compat.rrv;

import cc.cassian.rrv.api.ReliableRecipeViewerClientPlugin;
import mcjty.lib.compat.rrv.RrvCompatibility;
import mcjty.lib.compat.rrv.RrvCraftingTransfer;
import mcjty.lib.container.GenericContainer;
import mcjty.rftoolsstorage.compat.jei.PacketSendRecipe;
import mcjty.rftoolsstorage.modules.modularstorage.blocks.ModularStorageContainer;
import mcjty.rftoolsstorage.modules.scanner.blocks.RemoteStorageScannerContainer;
import mcjty.rftoolsstorage.modules.scanner.blocks.StorageScannerContainer;
import mcjty.rftoolsstorage.setup.RFToolsStorageMessages;

public class RFToolsStorageRrvPlugin implements ReliableRecipeViewerClientPlugin {

    @Override
    public void onIntegrationInitialize() {
        if (RrvCompatibility.isSupported()) {
            register(ModularStorageContainer.class);
            register(StorageScannerContainer.class);
            register(RemoteStorageScannerContainer.class);
        }
    }

    private static void register(Class<? extends GenericContainer> menuClass) {
        RrvCraftingTransfer.registerGhostTransfer(menuClass, PacketSendRecipe.TYPE,
                (menu, stacks) -> RFToolsStorageMessages.sendToServer(PacketSendRecipe.create(stacks, menu.getPos())));
    }
}
