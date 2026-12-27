package mcjty.rftoolsstorage.craftinggrid;

import io.netty.handler.codec.DecoderException;
import mcjty.lib.container.GenericContainer;
import mcjty.lib.varia.LevelTools;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.CraftingContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceKey;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.List;

public class PacketGridSync {

    private static final int SAVED_RECIPES = 6;

    protected BlockPos pos;
    protected ResourceKey<Level> type;
    private List<ItemStack[]> recipes;

    public void convertFromBytes(FriendlyByteBuf buf) {
        if (buf.readBoolean()) {
            pos = buf.readBlockPos();
        } else {
            pos = null;
        }
        type = LevelTools.getId(buf.readResourceLocation());
        if (buf.readInt() != SAVED_RECIPES) {
            throw new DecoderException("Invalid saved recipe count");
        }
        recipes = new ArrayList<>(SAVED_RECIPES);
        for (int i = 0; i < SAVED_RECIPES; i++) {
            recipes.add(readRecipe(buf));
        }
    }

    static ItemStack[] readRecipe(FriendlyByteBuf buf) {
        if (buf.readInt() != RecipeDataLimits.RECIPE_SLOTS) {
            throw new DecoderException("Invalid recipe size");
        }
        ItemStack[] stacks = new ItemStack[RecipeDataLimits.RECIPE_SLOTS];
        for (int i = 0; i < stacks.length; i++) {
            stacks[i] = buf.readItem();
        }
        return stacks;
    }

    public void convertToBytes(FriendlyByteBuf buf) {
        if (pos != null) {
            buf.writeBoolean(true);
            buf.writeBlockPos(pos);
        } else {
            buf.writeBoolean(false);
        }
        buf.writeResourceLocation(type.location());
        buf.writeInt(recipes.size());
        for (ItemStack[] recipe : recipes) {
            buf.writeInt(recipe.length);
            for (ItemStack stack : recipe) {
                buf.writeItem(stack);
            }
        }
    }

    protected void init(BlockPos pos, ResourceKey<Level> type, CraftingGrid grid) {
        this.pos = pos;
        this.type = type;
        recipes = new ArrayList<>();
        for (int i = 0; i < SAVED_RECIPES; i++) {
            RFCraftingRecipe recipe = grid.getRecipe(i);
            CraftingContainer inventory = recipe.getInventory();
            ItemStack[] stacks = new ItemStack[RecipeDataLimits.RECIPE_SLOTS];
            stacks[0] = recipe.getResult();
            for (int j = 0 ; j < 9 ; j++) {
                stacks[j+1] = inventory.getItem(j);
            }
            recipes.add(stacks);
        }
    }

    private boolean hasValidShape() {
        return recipes.size() == SAVED_RECIPES
                && recipes.stream().allMatch(recipe -> recipe.length == RecipeDataLimits.RECIPE_SLOTS);
    }

    CraftingGridProvider applyFromClient(Player player, List<ItemStack> active) {
        CraftingGridProvider provider = StorageMenuAccess.openGrid(player, pos, type);
        if (provider == null || active.size() != RecipeDataLimits.RECIPE_SLOTS || !hasValidShape()) {
            return null;
        }
        // Check the whole update before changing any saved recipe or ghost slot.
        List<ItemStack> all = new ArrayList<>(active);
        recipes.forEach(recipe -> all.addAll(List.of(recipe)));
        if (!RecipeDataLimits.acceptsData(all)) {
            return null;
        }
        applyRecipes(provider);
        return provider;
    }

    void handleMessage(Player player) {
        if (player.level().isClientSide && player.containerMenu instanceof GenericContainer menu
                && menu.getTe() instanceof CraftingGridProvider provider
                && (pos == null || pos.equals(menu.getTe().getBlockPos())) && hasValidShape()) {
            applyRecipes(provider);
        }
    }

    private void applyRecipes(CraftingGridProvider provider) {
        for (int i = 0; i < recipes.size(); i++) {
            provider.setRecipe(i, recipes.get(i));
        }
    }
}
