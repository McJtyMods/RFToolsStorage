package mcjty.rftoolsstorage.craftinggrid;

import mcjty.lib.container.GenericContainer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public record PacketGridSync(
        BlockPos pos,
        ResourceKey<Level> type,
        List<Recipe> recipes) {

    private static final int SAVED_RECIPES = 6;

    public record Recipe(List<ItemStack> stacks) {

        public static final StreamCodec<RegistryFriendlyByteBuf, Recipe> STREAM_CODEC = StreamCodec.composite(
                ItemStack.OPTIONAL_STREAM_CODEC.apply(ByteBufCodecs.list(RecipeDataLimits.RECIPE_SLOTS)), Recipe::stacks,
                Recipe::new
        );
    }

    public static final StreamCodec<RegistryFriendlyByteBuf, PacketGridSync> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.optional(BlockPos.STREAM_CODEC), s -> Optional.ofNullable(s.pos),
            ResourceKey.streamCodec(Registries.DIMENSION).apply(ByteBufCodecs::optional), s -> Optional.ofNullable(s.type),
            Recipe.STREAM_CODEC.apply(ByteBufCodecs.list(SAVED_RECIPES)), PacketGridSync::recipes,
            (pos, type, recipes) -> new PacketGridSync(pos.orElse(null), type.orElse(null), recipes)
    );

    public PacketGridSync(BlockPos pos, ResourceKey<Level> type, CraftingGrid grid) {
        this(pos, type, getRecipes(grid));
    }

    private static List<Recipe> getRecipes(CraftingGrid grid) {
        List<Recipe> recipes = new ArrayList<>();
        for (int i = 0; i < SAVED_RECIPES; i++) {
            RFCraftingRecipe recipe = grid.getRecipe(i);
            List<ItemStack> inventory = recipe.getInventory();
            List<ItemStack> stacks = new ArrayList<>();
            stacks.add(recipe.getResult());
            for (int j = 0 ; j < 9 ; j++) {
                stacks.add(inventory.get(j));
            }
            recipes.add(new Recipe(stacks));
        }
        return recipes;
    }

    private boolean hasValidShape() {
        return recipes.size() == SAVED_RECIPES
                && recipes.stream().allMatch(recipe -> recipe.stacks().size() == RecipeDataLimits.RECIPE_SLOTS);
    }

    CraftingGridProvider applyFromClient(Player player, List<ItemStack> active) {
        CraftingGridProvider provider = StorageMenuAccess.openGrid(player, pos, type);
        if (provider == null || active.size() != RecipeDataLimits.RECIPE_SLOTS || !hasValidShape()) {
            return null;
        }
        // Check the whole update before changing any saved recipe or ghost slot.
        List<ItemStack> all = new ArrayList<>(active);
        recipes.forEach(recipe -> all.addAll(recipe.stacks()));
        if (!RecipeDataLimits.acceptsData(player.level(), all)) {
            return null;
        }
        applyRecipes(provider);
        return provider;
    }

    void handleMessage(Player player) {
        if (player.level().isClientSide() && player.containerMenu instanceof GenericContainer menu
                && menu.getBe() instanceof CraftingGridProvider provider
                && (pos == null || pos.equals(menu.getBe().getBlockPos())) && hasValidShape()) {
            applyRecipes(provider);
        }
    }

    private void applyRecipes(CraftingGridProvider provider) {
        for (int i = 0; i < recipes.size(); i++) {
            provider.setRecipe(i, recipes.get(i).stacks().toArray(ItemStack[]::new));
        }
    }
}
