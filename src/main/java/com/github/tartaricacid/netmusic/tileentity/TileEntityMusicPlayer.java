package com.github.tartaricacid.netmusic.tileentity;

import com.github.tartaricacid.netmusic.api.resolver.MusicPlayResolverManager;
import com.github.tartaricacid.netmusic.init.InitBlocks;
import com.github.tartaricacid.netmusic.inventory.MusicPlayerInv;
import com.github.tartaricacid.netmusic.item.ItemMusicCD;
import com.github.tartaricacid.netmusic.item.ItemMusicCD.SongInfo;
import com.github.tartaricacid.netmusic.network.NetworkHandler;
import com.github.tartaricacid.netmusic.network.message.PlayerActionMessage;
import com.github.tartaricacid.netmusic.network.message.PlayerSearchMessage;
import com.github.tartaricacid.netmusic.network.message.PlayerOptionsMessage;
import com.github.tartaricacid.netmusic.network.message.PlayerStateMessage;
import com.github.tartaricacid.netmusic.network.message.PlaylistMessage;
import com.github.tartaricacid.netmusic.server.MusicService;
import com.mojang.datafixers.util.Pair;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.NonNullList;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.NotNull;
import org.jspecify.annotations.Nullable;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.stream.Collectors;
import java.util.HashSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import static com.github.tartaricacid.netmusic.block.BlockMusicPlayer.CYCLE_DISABLE;

public class TileEntityMusicPlayer extends BlockEntity implements MusicPlayerInv {
    private static final String IS_PLAY_TAG = "IsPlay";
    private static final String SIGNAL_TAG = "RedStoneSignal";
    private static final String SONGS_TAG = "Songs";
    private static final String CURRENT_TAG = "CurrentSong";
    private static final String MODE_TAG = "PlayMode";
    private static final String POSITION_TAG = "Position";
    private static final String HAS_SONGS_TAG = "HasSongs";
    private static final String KEEP_LOADED_TAG = "KeepLoaded";
    private static final double VIEW_DISTANCE = 10;
    private static final int MAX_FAILURES = 5;
    private static final long CLICK_INTERVAL_NANOS = 150_000_000L;

    /**
     * 漏斗放进来的唱片。玩家手里的唱片只抄歌名，不收走
     */
    private final NonNullList<ItemStack> items = NonNullList.withSize(1, ItemStack.EMPTY);
    private final Playlist playlist = new Playlist();

    private boolean isPlay = false;
    private boolean hasSignal = false;
    /**
     * 放歌时让所在区块一直加载。默认关，不然放台唱片机就能挂机
     */
    private boolean keepLoaded = false;
    /**
     * 客户端不收整份歌单，只知道有没有歌
     */
    private boolean hasSongs = false;

    // 以下只在服务端用
    private @Nullable SongInfo discSong;
    private @Nullable PlaySession session;
    private boolean resolving;
    private int playRequest;
    private long positionMs;
    private long lastClick;
    private final Set<ServerPlayer> viewers = Collections.newSetFromMap(new IdentityHashMap<>());

    public TileEntityMusicPlayer(BlockPos blockPos, BlockState blockState) {
        super(InitBlocks.MUSIC_PLAYER_TE, blockPos, blockState);
    }

    @Override
    public void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        ContainerHelper.saveAllItems(output, items);
        output.putBoolean(IS_PLAY_TAG, isPlay);
        output.putBoolean(SIGNAL_TAG, hasSignal);
        output.putBoolean(KEEP_LOADED_TAG, keepLoaded);
        output.putLong(POSITION_TAG, position());
        savePlaylist(output);
    }

    /**
     * 拆下来的唱片机也带着歌单
     */
    public void savePlaylist(ValueOutput output) {
        ValueOutput.TypedOutputList<SongInfo> list = output.list(SONGS_TAG, SongInfo.CODEC);
        playlist.songs().forEach(list::add);
        output.putInt(CURRENT_TAG, playlist.currentIndex());
        output.putString(MODE_TAG, playlist.mode().id);
    }

    @Override
    public void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        // Items 为空时 ContainerHelper.loadAllItems() 不会清空 items
        items.clear();
        ContainerHelper.loadAllItems(input, items);
        isPlay = input.getBooleanOr(IS_PLAY_TAG, false);
        hasSignal = input.getBooleanOr(SIGNAL_TAG, false);
        keepLoaded = input.getBooleanOr(KEEP_LOADED_TAG, false);
        positionMs = input.getLongOr(POSITION_TAG, 0);
        discSong = ItemMusicCD.getSongInfo(getItem(0));

        Optional<ValueInput.TypedInputList<SongInfo>> songs = input.list(SONGS_TAG, SongInfo.CODEC);
        if (songs.isPresent()) {
            playlist.load(songs.get().stream().toList(), input.getIntOr(CURRENT_TAG, 0), Playlist.Mode.byId(input.getStringOr(MODE_TAG, "")));
        } else {
            // 旧版只有一张唱片，没有歌单
            boolean cycle = getBlockState().hasProperty(CYCLE_DISABLE) && !getBlockState().getValue(CYCLE_DISABLE);
            playlist.load(discSong == null ? List.of() : List.of(discSong), 0, cycle ? Playlist.Mode.SINGLE : Playlist.Mode.SEQUENCE);
        }
        hasSongs = input.getBooleanOr(HAS_SONGS_TAG, !playlist.isEmpty());
    }

    @Override
    public CompoundTag getUpdateTag(HolderGetter.Provider provider) {
        CompoundTag tag = this.saveWithoutMetadata(provider);
        tag.remove(SONGS_TAG);
        tag.putBoolean(HAS_SONGS_TAG, !playlist.isEmpty());
        return tag;
    }

    @Nullable
    @Override
    public Packet<@NotNull ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override
    public NonNullList<ItemStack> getItems() {
        return items;
    }

    @Override
    public ItemStack getItem(int slot) {
        return getItems().get(slot);
    }

    public boolean isPlay() {
        return isPlay;
    }

    public boolean hasSongs() {
        return level != null && level.isClientSide() ? hasSongs : !playlist.isEmpty();
    }

    private long position() {
        return session == null ? positionMs : session.positionMs();
    }

    /**
     * 停在当前位置，再播放时接着放
     */
    public void pause() {
        endSession();
        isPlay = false;
        setChanged();
    }

    /**
     * 红石触发：从当前这首的开头放
     */
    public void playFromStart() {
        play(playlist.current(), 0, null, 0);
        setChanged();
    }

    /**
     * 开始播放。查播放地址要联网，查到之前先不算在播放
     *
     * @param starter  点播放的人，放不了时告诉他原因；自动换歌或红石触发时为空
     * @param failures 自动换歌时已经连续跳过了几首放不了的
     */
    private void play(Playlist.@Nullable Entry entry, long fromMs, @Nullable ServerPlayer starter, int failures) {
        if (entry == null || !(level instanceof ServerLevel serverLevel)) {
            return;
        }
        endSession();
        positionMs = fromMs;
        int request = ++playRequest;
        resolving = true;
        MusicPlayResolverManager.resolve(entry.song().clone())
                .thenCompose(song -> MusicService.resolve(song.songUrl).thenApply(playable -> Pair.of(song, playable)))
                .whenCompleteAsync((result, error) -> {
                    // 等待期间停了、方块被拆或换了歌，就当没这回事
                    if (request != playRequest || isRemoved()) {
                        return;
                    }
                    resolving = false;
                    if (error != null) {
                        onFailure(error, starter, failures);
                        return;
                    }
                    SongInfo song = result.getFirst();
                    String title = song.artists == null || song.artists.isEmpty()
                            ? song.songName : song.songName + " - " + String.join(" / ", song.artists);
                    session = new PlaySession(worldPosition, song.songUrl, title, song.songTime, result.getSecond(), positionMs);
                    isPlay = true;
                    setChanged();
                    session.updateListeners(serverLevel);
                    renewTicket();
                }, serverLevel.getServer());
        pushState();
    }

    private void onFailure(Throwable error, @Nullable ServerPlayer starter, int failures) {
        // 自动换歌碰到放不了的就跳过，别让整个歌单停在这一首
        if (starter == null && isPlay && playlist.entries().size() > 1 && failures + 1 < MAX_FAILURES) {
            Playlist.Entry next = playlist.next(playlist.mode() != Playlist.Mode.SINGLE);
            if (next != null) {
                play(next, 0, null, failures + 1);
                return;
            }
        }
        isPlay = false;
        setChanged();
        if (starter != null && !starter.hasDisconnected()) {
            starter.sendSystemMessage(Component.translatable(MusicService.reason(error)).withStyle(ChatFormatting.RED));
        }
    }

    private void endSession() {
        playRequest++;
        resolving = false;
        if (session != null) {
            positionMs = session.positionMs();
            session.stop();
            session = null;
        }
    }

    /**
     * @return 提示的语言键
     */
    public String addSong(SongInfo song, ServerPlayer player) {
        boolean first = playlist.isEmpty();
        Playlist.Entry entry = playlist.add(song);
        if (entry == null) {
            return "gui.netmusic.player.full";
        }
        if (first) {
            play(entry, 0, player, 0);
        }
        setChanged();
        pushList();
        return "gui.netmusic.player.added";
    }

    /**
     * 整张歌单一次加进来，已经有的不重复加
     *
     * @return 加了几首
     */
    public int addSongs(List<SongInfo> songs, ServerPlayer player) {
        boolean first = playlist.isEmpty();
        Set<String> have = songUrls();
        int added = 0;
        for (SongInfo song : songs) {
            if (room() > 0 && have.add(song.songUrl)) {
                playlist.add(song);
                added++;
            }
        }
        if (added > 0) {
            if (first) {
                play(playlist.current(), 0, player, 0);
            }
            setChanged();
            pushList();
        }
        return added;
    }

    public Set<String> songUrls() {
        return playlist.songs().stream().map(song -> song.songUrl).collect(Collectors.toCollection(HashSet::new));
    }

    /**
     * 还放得下几首
     */
    public int room() {
        return Playlist.MAX_SONGS - playlist.entries().size();
    }

    private void clear() {
        if (playlist.isEmpty()) {
            return;
        }
        endSession();
        isPlay = false;
        positionMs = 0;
        playlist.clear();
        setChanged();
        pushList();
    }

    /**
     * 界面打开期间才能操作，而且人不能走远
     */
    @Nullable
    public static TileEntityMusicPlayer viewedBy(ServerPlayer player, BlockPos pos) {
        if (!player.level().isLoaded(pos) || !(player.level().getBlockEntity(pos) instanceof TileEntityMusicPlayer te)) {
            return null;
        }
        return te.viewers.contains(player) && te.inReach(player) ? te : null;
    }

    private boolean inReach(ServerPlayer player) {
        return !player.hasDisconnected() && !player.isRemoved() && player.level() == level
                && player.position().distanceToSqr(Vec3.atCenterOf(worldPosition)) <= VIEW_DISTANCE * VIEW_DISTANCE;
    }

    public void open(ServerPlayer player) {
        viewers.add(player);
        NetworkHandler.sendToClientPlayer(new PlaylistMessage(worldPosition, true, playlist.entries()), player);
        NetworkHandler.sendToClientPlayer(state(), player);
        NetworkHandler.sendToClientPlayer(new PlayerOptionsMessage(worldPosition, keepLoaded), player);
    }

    /**
     * 把漏斗放进来的唱片还给玩家，歌留在歌单里
     */
    public ItemStack takeDisc() {
        ItemStack disc = getItem(0);
        if (!disc.isEmpty()) {
            items.set(0, ItemStack.EMPTY);
            discSong = null;
            setChanged();
        }
        return disc;
    }

    public void onAction(ServerPlayer player, PlayerActionMessage.Action action, int value) {
        switch (action) {
            case CLOSE -> viewers.remove(player);
            case MODE -> {
                playlist.setMode(playlist.mode().next());
                setChanged();
            }
            case REMOVE -> remove(value);
            case CLEAR -> clear();
            case KEEP_LOADED -> {
                keepLoaded = value != 0;
                setChanged();
                renewTicket();
                push(new PlayerOptionsMessage(worldPosition, keepLoaded));
            }
            case MOVE_UP, MOVE_DOWN -> {
                if (playlist.move(value, action == PlayerActionMessage.Action.MOVE_UP ? -1 : 1)) {
                    setChanged();
                    pushList();
                }
            }
            case ADD -> {
                List<SongInfo> results = PlayerSearchMessage.results(player);
                if (value >= 0 && value < results.size()) {
                    PlayerSearchMessage.reply(player, addSong(results.get(value), player), List.of());
                }
            }
            default -> {
                // 这几个会让所有听众重新下载，连点时只认第一下
                long now = System.nanoTime();
                if (now - lastClick < CLICK_INTERVAL_NANOS) {
                    pushState();
                    return;
                }
                lastClick = now;
                control(player, action, value);
            }
        }
    }

    private void control(ServerPlayer player, PlayerActionMessage.Action action, int value) {
        switch (action) {
            case TOGGLE -> {
                if (isPlay || resolving) {
                    pause();
                } else {
                    play(playlist.current(), positionMs, player, 0);
                }
            }
            case NEXT -> play(playlist.next(false), 0, player, 0);
            case PREVIOUS -> play(playlist.previous(), 0, player, 0);
            case PLAY -> play(playlist.select(value), 0, player, 0);
            case SEEK -> seek(value);
            default -> {
            }
        }
    }

    private void seek(int ms) {
        Playlist.Entry entry = playlist.current();
        if (entry == null || !(level instanceof ServerLevel serverLevel)) {
            return;
        }
        long target = Math.clamp(ms, 0L, Math.max(0, entry.song().songTime * 1000L - 1000));
        if (session != null) {
            session.seek(target, serverLevel);
        } else {
            positionMs = target;
        }
        setChanged();
    }

    private void remove(int id) {
        Playlist.Entry current = playlist.current();
        boolean wasCurrent = current != null && current.id() == id;
        if (!playlist.remove(id)) {
            return;
        }
        if (wasCurrent) {
            boolean keepPlaying = isPlay;
            endSession();
            positionMs = 0;
            if (keepPlaying && !playlist.isEmpty()) {
                play(playlist.current(), 0, null, 0);
            } else {
                isPlay = false;
            }
        }
        setChanged();
        pushList();
    }

    /**
     * 开了常加载才续。打开开关和开始放歌时也马上续一次，免得人立刻传送走，区块先卸载了
     */
    private void renewTicket() {
        if (keepLoaded && session != null && level instanceof ServerLevel serverLevel) {
            session.keepLoaded(serverLevel);
        }
    }

    private void pushList() {
        push(new PlaylistMessage(worldPosition, false, playlist.entries()));
        pushState();
    }

    private void pushState() {
        if (!viewers.isEmpty()) {
            push(state());
        }
    }

    private PlayerStateMessage state() {
        Playlist.Entry current = playlist.current();
        int duration = current == null ? 0 : current.song().songTime * 1000;
        return new PlayerStateMessage(worldPosition, current == null ? 0 : current.id(), playlist.mode().id,
                session != null, resolving, duration, (int) (session == null ? positionMs : session.elapsedMs()));
    }

    private void push(CustomPacketPayload message) {
        viewers.removeIf(player -> !inReach(player));
        viewers.forEach(player -> NetworkHandler.sendToClientPlayer(message, player));
    }

    @Override
    public void setRemoved() {
        endSession();
        super.setRemoved();
    }

    /**
     * 漏斗换唱片时，歌单跟着换
     */
    private void syncDisc() {
        SongInfo now = ItemMusicCD.getSongInfo(getItem(0));
        if (Objects.equals(now, discSong)) {
            return;
        }
        Playlist.Entry old = discSong == null ? null : playlist.find(discSong);
        discSong = now == null ? null : now.clone();
        if (old != null) {
            if (old == playlist.current()) {
                endSession();
                isPlay = false;
                positionMs = 0;
            }
            playlist.remove(old.id());
        }
        if (now != null) {
            Playlist.Entry entry = playlist.find(now);
            if (entry == null) {
                entry = playlist.add(now);
            }
            if (entry != null && !isPlay) {
                playlist.select(entry.id());
                positionMs = 0;
            }
        }
        pushList();
    }

    @Override
    public void setChanged() {
        if (level != null && !level.isClientSide()) {
            syncDisc();
            pushState();
        }
        super.setChanged();
        if (level != null) {
            BlockState state = level.getBlockState(worldPosition);
            level.sendBlockUpdated(worldPosition, state, state, Block.UPDATE_ALL);
        }
    }

    public boolean hasSignal() {
        return hasSignal;
    }

    public void setSignal(boolean signal) {
        this.hasSignal = signal;
    }

    public static void tick(Level level, BlockPos blockPos, BlockState blockState, TileEntityMusicPlayer te) {
        if (!te.isPlay || te.resolving || !(level instanceof ServerLevel serverLevel)) {
            return;
        }
        PlaySession session = te.session;
        if (session == null) {
            // 服务器重启前或区块卸载前正在放，接着放
            if (te.playlist.isEmpty()) {
                te.pause();
            } else {
                te.play(te.playlist.current(), te.positionMs, null, 0);
            }
            return;
        }
        if (session.finished()) {
            te.endSession();
            te.positionMs = 0;
            Playlist.Entry next = te.playlist.next(true);
            if (next == null) {
                te.pause();
            } else {
                te.play(next, 0, null, 0);
                te.setChanged();
            }
            return;
        }
        long time = level.getGameTime();
        if (time % 10 == 0) {
            session.updateListeners(serverLevel);
        }
        if (time % 40 == 0) {
            te.renewTicket();
        }
        if (time % 200 == 0) {
            // 记下放到哪了，重启后能接上
            level.blockEntityChanged(blockPos);
        }
    }
}
