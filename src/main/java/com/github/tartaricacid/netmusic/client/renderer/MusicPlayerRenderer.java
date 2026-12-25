package com.github.tartaricacid.netmusic.client.renderer;

import com.github.tartaricacid.netmusic.api.lyric.LyricTimeline;
import com.github.tartaricacid.netmusic.client.audio.SyncedMusicPlayer;
import com.github.tartaricacid.netmusic.client.event.ConfigEvent;
import com.github.tartaricacid.netmusic.client.lyric.LyricStyle;
import com.github.tartaricacid.netmusic.client.model.ModelMusicPlayer;
import com.github.tartaricacid.netmusic.config.GeneralConfig;
import com.github.tartaricacid.netmusic.tileentity.TileEntityMusicPlayer;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

import static com.github.tartaricacid.netmusic.client.model.ModelMusicPlayer.TEXTURE;

public class MusicPlayerRenderer implements BlockEntityRenderer<TileEntityMusicPlayer, MusicPlayerRenderState> {
    private final ModelMusicPlayer.Block model;
    private final Font font;

    public MusicPlayerRenderer(BlockEntityRendererProvider.Context context) {
        this.model = new ModelMusicPlayer.Block(context.bakeLayer(ModelMusicPlayer.LAYER));
        this.font = context.font();
    }

    public static AABB getAABB(BlockPos pStart, BlockPos pEnd) {
        return new AABB(pStart.getX(), pStart.getY(), pStart.getZ(), pEnd.getX(), pEnd.getY(), pEnd.getZ());
    }

    @Override
    public MusicPlayerRenderState createRenderState() {
        return new MusicPlayerRenderState();
    }

    @Override
    public void extractRenderState(TileEntityMusicPlayer te, MusicPlayerRenderState state, float partialTicks, Vec3 camera,
                                   ModelFeatureRenderer.@Nullable CrumblingOverlay breakProgress) {
        BlockEntityRenderer.super.extractRenderState(te, state, partialTicks, camera, breakProgress);

        state.facing = te.getBlockState().getValue(HorizontalDirectionalBlock.FACING);
        state.hasDisc = te.hasSongs();
        if (state.hasDisc && te.isPlay()) {
            state.discRotation = (float) ((2 * Math.PI / 40) * (((double) System.currentTimeMillis() / 50) % 40));
        }

        // 每帧都重新算，免得留着上一句
        state.currentLine = Component.empty();
        state.translatedLine = null;
        SyncedMusicPlayer.Track track = SyncedMusicPlayer.at(te.getBlockPos());
        if (track == null || !GeneralConfig.ENABLE_PLAYER_LYRICS.get() || LyricStyle.current() != LyricStyle.BLOCK) {
            return;
        }
        long elapsed = track.elapsedMs();
        int index = track.lyric().indexAt(elapsed);
        if (index < 0) {
            state.currentLine = Component.literal(track.songName());
            state.currentLyricColor = ConfigEvent.PLAYER_TRANSLATED_COLOR;
            state.y = 0.5f;
            return;
        }
        LyricTimeline.Line line = track.lyric().lines().get(index);
        // 唱过的字换成亮色
        MutableComponent text = Component.empty();
        for (LyricTimeline.Word word : line.words()) {
            int color = elapsed >= word.startMs() ? ConfigEvent.PLAYER_TRANSLATED_COLOR : ConfigEvent.PLAYER_ORIGINAL_COLOR;
            text.append(Component.literal(word.text()).withColor(color & 0xFFFFFF));
        }
        state.currentLine = text;
        state.currentLyricColor = ConfigEvent.PLAYER_TRANSLATED_COLOR;
        state.transLyricColor = ConfigEvent.PLAYER_ORIGINAL_COLOR;
        state.y = 0.5f;
        if (GeneralConfig.LYRIC_TRANSLATION.get() && !line.translation().isEmpty()) {
            state.translatedLine = Component.literal(line.translation());
        }
    }

    @Override
    public void submit(MusicPlayerRenderState state, PoseStack poseStack, SubmitNodeCollector submitNodeCollector, CameraRenderState camera) {
        submitMusicPlayer(state, poseStack, submitNodeCollector);
        submitLyric(state, poseStack, submitNodeCollector, camera);
    }

    public void submitMusicPlayer(MusicPlayerRenderState state, PoseStack matrixStack, SubmitNodeCollector submitNode) {
        matrixStack.pushPose();
        matrixStack.scale(0.75f, 0.75f, 0.75f);
        matrixStack.translate(0.5 / 0.75, 1.5, 0.5 / 0.75);
        matrixStack.rotate(Axis.YP.rotationDegrees(180 - state.facing.get2DDataValue() * 90));
        matrixStack.rotate(Axis.ZP.rotationDegrees(180));
        submitNode.submitModel(model, state, matrixStack, TEXTURE, state.lightCoords,
                OverlayTexture.NO_OVERLAY, 0);
        matrixStack.popPose();
    }

    private void submitLyric(MusicPlayerRenderState state, PoseStack poseStack,
                             SubmitNodeCollector submitNode, CameraRenderState camera) {
        MutableComponent currentLine = state.currentLine;
        MutableComponent translatedLine = state.translatedLine;

        if (currentLine.equals(Component.empty()) && translatedLine == null) {
            return;
        }

        int currentLyricColor = state.currentLyricColor;
        int transLyricColor = state.transLyricColor;
        float y = state.y;

        poseStack.pushPose();
        poseStack.translate(0.5, 1.625, 0.5);
        poseStack.rotate(Axis.YN.rotationDegrees(camera.yRot));
        poseStack.rotate(Axis.XN.rotationDegrees(-camera.xRot));
        poseStack.scale(-0.025F, -0.025F, -0.025F);

        float opacity = Minecraft.getInstance().options.getBackgroundOpacity(0.25F);
        int bgColor = (int) (opacity * 255.0F) << 24;

        if (!currentLine.equals(Component.empty())) {
            float currentLineWidth = (float) (-this.font.width(currentLine) / 2);
            FormattedCharSequence text = currentLine.getVisualOrderText();
            submitNode.submitText(poseStack, currentLineWidth, -y, text,
                    false, Font.DisplayMode.NORMAL, LightCoordsUtil.FULL_BRIGHT,
                    currentLyricColor, bgColor, 0);
        }

        if (translatedLine != null) {
            float translatedLineWidth = (float) (-this.font.width(translatedLine) / 2);
            FormattedCharSequence text = translatedLine.getVisualOrderText();
            submitNode.submitText(poseStack, translatedLineWidth, -y + 11, text,
                    false, Font.DisplayMode.NORMAL, LightCoordsUtil.FULL_BRIGHT,
                    transLyricColor, bgColor, 0);
        }

        poseStack.popPose();
    }
}