/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5082
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.applemusicartwork;

import android.annotation.SuppressLint;
import android.graphics.Matrix;
import android.graphics.SurfaceTexture;
import android.media.MediaPlayer;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.ImageView;

import androidx.annotation.Nullable;

import java.io.File;
import java.io.IOException;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;

/**
 * Plays an artwork video in a loop over the player artwork, while the player artwork is shown
 * and the music plays.
 */
@SuppressLint("ViewConstructor")
final class AnimatedArtworkView extends TextureView
        implements TextureView.SurfaceTextureListener, ViewTreeObserver.OnPreDrawListener {

    private static final int MINI_PLAYER_ID = ResourceUtils.getIdentifier(ResourceType.ID, "mini_player");

    private final ImageView thumbnail;
    private final ViewGroup container;
    private final File file;
    private final boolean playerBackground;
    private final int originalThumbnailVisibility;
    @Nullable
    private View miniplayer;

    @Nullable
    private MediaPlayer player;
    @Nullable
    private Surface surface;
    private boolean prepared;
    /**
     * If the video shows its first frame. Until then the view is transparent.
     */
    private boolean rendering;
    private int videoWidth;
    private int videoHeight;

    /**
     * Adds a view that plays the artwork file over the player artwork, below the player controls.
     */
    static AnimatedArtworkView addAbove(ImageView thumbnail, File file) {
        ViewGroup parent = (ViewGroup) thumbnail.getParent();
        AnimatedArtworkView view = new AnimatedArtworkView(thumbnail, parent, file, false);
        parent.addView(view, parent.indexOfChild(thumbnail) + 1,
                new ViewGroup.LayoutParams(thumbnail.getLayoutParams()));
        return view;
    }

    /** Adds a Spotify Canvas behind the full player controls, spanning the player page. */
    static AnimatedArtworkView addPlayerBackground(ImageView thumbnail, ViewGroup playerPage, File file) {
        AnimatedArtworkView view = new AnimatedArtworkView(thumbnail, playerPage, file, true);
        // Hide immediately so the still thumbnail cannot cover the first Canvas frames.
        thumbnail.setVisibility(INVISIBLE);
        playerPage.addView(view, 0, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return view;
    }

    private AnimatedArtworkView(ImageView thumbnail, ViewGroup container, File file, boolean playerBackground) {
        super(thumbnail.getContext());
        this.thumbnail = thumbnail;
        this.container = container;
        this.file = file;
        this.playerBackground = playerBackground;
        this.originalThumbnailVisibility = thumbnail.getVisibility();
        this.miniplayer = playerBackground && MINI_PLAYER_ID != 0
                ? thumbnail.getRootView().findViewById(MINI_PLAYER_ID) : null;

        setOpaque(!playerBackground);
        setAlpha(0);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setSurfaceTextureListener(this);
    }

    /**
     * @return If this view plays the file over the thumbnail.
     */
    boolean shows(@Nullable ImageView thumbnail, @Nullable ViewGroup container,
                  @Nullable File file, boolean playerBackground) {
        return this.thumbnail == thumbnail && this.container == container
                && this.file.equals(file) && this.playerBackground == playerBackground
                && getParent() == container;
    }

    void remove() {
        if (getParent() instanceof ViewGroup parent) {
            parent.removeView(this);
        }
        if (playerBackground && thumbnail.getVisibility() == INVISIBLE) {
            thumbnail.setVisibility(originalThumbnailVisibility);
        }
        releasePlayer();
    }

    /**
     * Plays the video while the music plays and the view is shown, and pauses it otherwise.
     */
    void updatePlayback() {
        MediaPlayer player = this.player;
        if (player == null || !prepared) return;

        final boolean play = AppleMusicArtworkPatch.isMusicPlaying() && getVisibility() == VISIBLE;
        if (play != player.isPlaying()) {
            if (play) {
                player.start();
            } else {
                player.pause();
            }
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        getViewTreeObserver().addOnPreDrawListener(this);
    }

    @Override
    protected void onDetachedFromWindow() {
        getViewTreeObserver().removeOnPreDrawListener(this);
        super.onDetachedFromWindow();
    }

    /**
     * Follows the player artwork for Apple artwork. Spotify Canvas instead spans player_page and
     * hides the square thumbnail so the portrait Canvas is not clipped to its bounds.
     */
    @Override
    public boolean onPreDraw() {
        try {
            final boolean collapsed = playerBackground && isMiniplayerCollapsed();
            final int visibility = playerBackground
                    ? (collapsed ? INVISIBLE : container.getVisibility())
                    : thumbnail.getVisibility();
            if (getVisibility() != visibility) {
                setVisibility(visibility);
                updatePlayback();
            }

            if (playerBackground) {
                final int thumbnailVisibility = collapsed ? originalThumbnailVisibility : INVISIBLE;
                if (thumbnail.getVisibility() != thumbnailVisibility) {
                    thumbnail.setVisibility(thumbnailVisibility);
                }
            }

            final float alpha = rendering ? (playerBackground ? 1f : thumbnail.getAlpha()) : 0;
            if (getAlpha() != alpha) {
                setAlpha(alpha);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onPreDraw failure", ex);
        }
        return true;
    }

    /** Mirrors the miniplayer's collapsed-state check so its normal artwork returns on minimize. */
    private boolean isMiniplayerCollapsed() {
        View miniplayer = this.miniplayer;
        if (miniplayer == null && MINI_PLAYER_ID != 0) {
            miniplayer = container.getRootView().findViewById(MINI_PLAYER_ID);
            this.miniplayer = miniplayer;
        }
        return miniplayer != null && miniplayer.isShown()
                && miniplayer.getAlpha() >= 0.85f && miniplayer.getHeight() > 0;
    }

    @Override
    public void onSurfaceTextureAvailable(SurfaceTexture surfaceTexture, int width, int height) {
        try {
            startPlayer(surfaceTexture);
        } catch (Exception ex) {
            Logger.printException(() -> "onSurfaceTextureAvailable failure", ex);
            AppleMusicArtworkPatch.onArtworkPlaybackError(this);
        }
    }

    @Override
    public void onSurfaceTextureSizeChanged(SurfaceTexture surfaceTexture, int width, int height) {
        applyCenterCrop();
    }

    @Override
    public boolean onSurfaceTextureDestroyed(SurfaceTexture surfaceTexture) {
        releasePlayer();
        return true;
    }

    @Override
    public void onSurfaceTextureUpdated(SurfaceTexture surfaceTexture) {
    }

    private void startPlayer(SurfaceTexture surfaceTexture) throws IOException {
        releasePlayer();

        MediaPlayer player = new MediaPlayer();
        this.player = player;
        surface = new Surface(surfaceTexture);
        player.setSurface(surface);
        player.setDataSource(file.getAbsolutePath());
        player.setVolume(0, 0);
        player.setLooping(true);
        player.setOnVideoSizeChangedListener((mediaPlayer, width, height) -> {
            videoWidth = width;
            videoHeight = height;
            applyCenterCrop();
        });
        player.setOnPreparedListener(mediaPlayer -> {
            prepared = true;
            updatePlayback();
        });
        player.setOnInfoListener((mediaPlayer, what, extra) -> {
            if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) {
                rendering = true;
                invalidate();
            }
            return false;
        });
        player.setOnErrorListener((mediaPlayer, what, extra) -> {
            Logger.printInfo(() -> "Artwork playback error: " + what + " extra: " + extra + " file: " + file);
            AppleMusicArtworkPatch.onArtworkPlaybackError(this);
            return true;
        });
        player.prepareAsync();
    }

    private void releasePlayer() {
        MediaPlayer player = this.player;
        if (player != null) {
            this.player = null;
            player.release();
        }

        Surface surface = this.surface;
        if (surface != null) {
            this.surface = null;
            surface.release();
        }

        prepared = false;
        rendering = false;
    }

    /** Fits the Canvas in the full player without cropping its portrait frame. */
    private void applyCenterCrop() {
        final int width = getWidth();
        final int height = getHeight();
        if (videoWidth <= 0 || videoHeight <= 0 || width == 0 || height == 0) return;

        // Show all of a portrait Spotify Canvas in the full-player page. Apple artwork keeps the
        // original center-crop behavior used for square album covers.
        final float scale = playerBackground
                ? Math.min((float) width / videoWidth, (float) height / videoHeight)
                : Math.max((float) width / videoWidth, (float) height / videoHeight);
        Matrix matrix = new Matrix();
        matrix.setScale(videoWidth * scale / width, videoHeight * scale / height, width / 2f, height / 2f);
        setTransform(matrix);
    }
}
