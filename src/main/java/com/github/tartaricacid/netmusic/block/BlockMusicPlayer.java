package com.github.tartaricacid.netmusic.block;

import com.github.tartaricacid.netmusic.init.InitBlocks;
import com.github.tartaricacid.netmusic.item.ItemMusicCD;
import com.github.tartaricacid.netmusic.tileentity.TileEntityMusicPlayer;
import com.github.tartaricacid.netmusic.network.message.PlaylistMessage;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.sounds.BlockSoundSets;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.redstone.Orientation;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.NotNull;
import org.jspecify.annotations.Nullable;

import java.util.List;

@SuppressWarnings("deprecation")
public class BlockMusicPlayer extends HorizontalDirectionalBlock implements EntityBlock {
    /**
     * 内部机制，只能用调试工具切换到此状态
     */
    public static final BooleanProperty CYCLE_DISABLE = BooleanProperty.create("cycle_disable");

    protected static final VoxelShape BLOCK_AABB = Block.box(2, 0, 2, 14, 6, 14);

    public BlockMusicPlayer(Identifier id) {
        super(BlockBehaviour.Properties.of()
                .setId(ResourceKey.create(Registries.BLOCK, id))
                .sound(BlockSoundSets.WOOD)
                .strength(0.5f)
                .noOcclusion());
        this.registerDefaultState(this.stateDefinition.any()
                .setValue(FACING, Direction.SOUTH));
    }

    public BlockMusicPlayer(Properties properties) {
        super(properties);
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new TileEntityMusicPlayer(pos, state);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, @NotNull BlockState> builder) {
        builder.add(FACING, CYCLE_DISABLE);
    }

    @Nullable
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        Direction direction = context.getHorizontalDirection().getOpposite();
        return this.defaultBlockState().setValue(FACING, direction);
    }

    @Override
    public boolean hasAnalogOutputSignal(BlockState blockState) {
        return true;
    }

    @Override
    public int getAnalogOutputSignal(BlockState state, Level level, BlockPos blockPos, Direction direction) {
        BlockEntity blockEntity = level.getBlockEntity(blockPos);
        if (!(blockEntity instanceof TileEntityMusicPlayer te)) {
            return 0;
        }
        if (!te.hasSongs()) {
            return 0;
        }
        if (te.isPlay()) {
            return 15;
        }
        return 7;
    }

    @Override
    public void neighborChanged(BlockState state, Level level, BlockPos blockPos, Block block,
                                @Nullable Orientation orientation, boolean isMoving) {
        playerMusic(level, blockPos, level.hasNeighborSignal(blockPos));
    }

    private static void playerMusic(Level level, BlockPos blockPos, boolean signal) {
        BlockEntity blockEntity = level.getBlockEntity(blockPos);
        if (!(blockEntity instanceof TileEntityMusicPlayer player)) {
            return;
        }
        if (signal == player.hasSignal()) {
            return;
        }
        if (signal) {
            if (player.isPlay()) {
                player.pause();
            } else {
                player.playFromStart();
            }
        }
        player.setSignal(signal);
        player.setChanged();
    }

    @Override
    public InteractionResult useItemOn(ItemStack stack, BlockState state, Level worldIn, BlockPos pos, Player playerIn, InteractionHand hand, BlockHitResult hit) {
        if (hand == InteractionHand.OFF_HAND) {
            return InteractionResult.PASS;
        }

        if (!(worldIn.getBlockEntity(pos) instanceof TileEntityMusicPlayer musicPlayer)) {
            return InteractionResult.PASS;
        }
        if (!(playerIn instanceof ServerPlayer player)) {
            return InteractionResult.SUCCESS;
        }

        ItemStack disc = musicPlayer.takeDisc();
        if (!disc.isEmpty()) {
            popResource(worldIn, pos, disc);
        }
        // 手里有写好的唱片就把歌加进歌单，唱片不收走
        ItemMusicCD.SongInfo info = ItemMusicCD.getSongInfo(stack);
        if (info != null) {
            String key = musicPlayer.addSong(info, player);
            boolean full = key.endsWith("full");
            player.sendOverlayMessage(Component.translatableWithFallback(key, full ? "歌单满了，先删掉几首" : "已加进歌单"));
        } else if (ServerPlayNetworking.canSend(player, PlaylistMessage.TYPE)) {
            musicPlayer.open(player);
        } else {
            player.sendOverlayMessage(Component.translatableWithFallback("message.netmusic.player.outdated", "你的网络音乐机模组是旧版，到服务器网站下载新的才能打开歌单"));
        }
        // 旧版客户端会以为唱片放进去了，把背包重新发一遍
        player.inventoryMenu.sendAllDataToRemote();
        return InteractionResult.SUCCESS;
    }

    @Override
    protected List<ItemStack> getDrops(BlockState state, LootParams.Builder builder) {
        List<ItemStack> stacks = super.getDrops(state, builder);
        BlockEntity blockEntity = builder.getOptionalParameter(LootContextParams.BLOCK_ENTITY);
        if (blockEntity instanceof TileEntityMusicPlayer musicPlayer) {
            if (musicPlayer.hasSongs()) {
                TagValueOutput output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, builder.getLevel().registryAccess());
                musicPlayer.savePlaylist(output);
                stacks.stream().filter(stack -> stack.is(asItem())).forEach(stack ->
                        BlockItem.setBlockEntityData(stack, InitBlocks.MUSIC_PLAYER_TE, output));
            }
            ItemStack disc = musicPlayer.getItem(0);
            if (!disc.isEmpty()) {
                stacks.add(disc);
            }
        }
        return stacks;
    }

    @Nullable
    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState blockState, BlockEntityType<T> entityType) {
        return !level.isClientSide() ? createTickerHelper(entityType, InitBlocks.MUSIC_PLAYER_TE, TileEntityMusicPlayer::tick) : null;
    }

    @Nullable
    @SuppressWarnings("all")
    protected static <E extends BlockEntity, A extends BlockEntity> BlockEntityTicker<A> createTickerHelper(
            BlockEntityType<A> entityType, BlockEntityType<E> type, BlockEntityTicker<? super E> ticker) {
        return type == entityType ? (BlockEntityTicker<A>) ticker : null;
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter worldIn, BlockPos pos, CollisionContext context) {
        return BLOCK_AABB;
    }

    @Override
    public RenderShape getRenderShape(BlockState state) {
        return RenderShape.MODEL;
    }

}
