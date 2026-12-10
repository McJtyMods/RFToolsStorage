package mcjty.rftoolsstorage.compat.jei;

import mcjty.lib.container.GenericContainer;
import mcjty.lib.network.PayloadContext;
import mcjty.lib.varia.ItemStackList;
import mcjty.rftoolsbase.api.compat.JEIRecipeAcceptor;
import mcjty.rftoolsstorage.RFToolsStorage;
import mcjty.rftoolsstorage.modules.modularstorage.blocks.ModularStorageContainer;
import mcjty.rftoolsstorage.modules.scanner.blocks.StorageScannerContainer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

import java.util.List;

public record PacketSendRecipe(List<ItemStack> stacks, BlockPos pos) implements CustomPacketPayload {

    public static final Identifier ID = Identifier.fromNamespaceAndPath(RFToolsStorage.MODID, "sendrecipe");
    public static final CustomPacketPayload.Type<PacketSendRecipe> TYPE = new Type<>(ID);

    public static final StreamCodec<RegistryFriendlyByteBuf, PacketSendRecipe> CODEC = StreamCodec.composite(
            ItemStack.OPTIONAL_LIST_STREAM_CODEC, PacketSendRecipe::stacks,
            BlockPos.STREAM_CODEC, PacketSendRecipe::pos,
            PacketSendRecipe::new
    );

    public static PacketSendRecipe create(ItemStackList items, BlockPos pos) {
        return new PacketSendRecipe(items, pos);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public void handle(PayloadContext ctx) {
        ctx.enqueueWork(() -> {
            var player = ctx.player();
            // A remote scanner can be in a different dimension from the player.
            if (player.containerMenu instanceof GenericContainer menu
                    && (menu instanceof ModularStorageContainer || menu instanceof StorageScannerContainer)
                    && menu.getBe() instanceof JEIRecipeAcceptor acceptor
                    && menu.getPos().equals(pos) && menu.stillValid(player) && stacks.size() == 10) {
                acceptor.setGridContents(stacks);
            }
        });
    }
}
