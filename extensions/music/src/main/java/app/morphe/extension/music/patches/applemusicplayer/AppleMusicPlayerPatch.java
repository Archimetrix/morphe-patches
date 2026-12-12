/*
 * Copyright 2026 Morphe.
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.applemusicplayer;

import android.annotation.SuppressLint;
import android.graphics.Color;
import android.graphics.Shader;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.graphics.RenderEffect;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.widget.ImageView;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.music.shared.AudioVideoModeAccess;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;

/** Full-player album art backdrop in audio mode, inspired by Apple Music's player. */
@SuppressWarnings("unused")
public final class AppleMusicPlayerPatch {
    private static final int PLAYER_PAGE_ID = ResourceUtils.getIdentifier(ResourceType.ID, "player_page");
    private static final int MINI_PLAYER_ID = ResourceUtils.getIdentifier(ResourceType.ID, "mini_player");
    private static final float MIN_PLAYER_HEIGHT = 0.5f;
    private static WeakReference<AudioVideoModeAccess> modeRef = new WeakReference<>(null);
    private static WeakReference<BackdropView> backdropRef = new WeakReference<>(null);

    private record ClipState(ViewGroup group, boolean clipChildren, boolean clipToPadding,
                             boolean clipToOutline) {}

    private AppleMusicPlayerPatch() {}

    /** Called from the artwork view's constructor hook. */
    public static void onPlayerThumbnail(ImageView thumbnail) {
        try {
            if (!(thumbnail.getParent() instanceof ViewGroup parent)) return;
            BackdropView old = backdropRef.get();
            if (old != null && old.getParent() instanceof ViewGroup oldParent) {
                old.getViewTreeObserver().removeOnPreDrawListener(old);
                oldParent.removeView(old);
                if (old.blurredBackdrop.getParent() instanceof ViewGroup blurParent) {
                    blurParent.removeView(old.blurredBackdrop);
                }
                old.restoreThumbnail();
            }

            ImageView blurredBackdrop = createBlurredBackdrop(thumbnail);
            BackdropView backdrop = new BackdropView(thumbnail, blurredBackdrop);
            ViewGroup page = findPlayerPage(thumbnail);
            ViewGroup host = page != null ? page : parent;
            View anchor = page != null ? childUnder(page, thumbnail) : thumbnail;
            int index = host.indexOfChild(anchor) + 1;
            host.addView(blurredBackdrop, index, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            host.addView(backdrop, index + 1, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            backdropRef = new WeakReference<>(backdrop);
            backdrop.updateMode(isAudioMode());
        } catch (Exception ex) {
            Logger.printException(() -> "Apple Music player backdrop setup failed", ex);
        }
    }

    /** Called at mode dispatcher construction and after each song/video switch. */
    public static void onAudioVideoModeChanged(AudioVideoModeAccess mode) {
        modeRef = new WeakReference<>(mode);
        BackdropView backdrop = backdropRef.get();
        if (backdrop != null) backdrop.updateMode(isAudioMode());
    }

    private static boolean isAudioMode() {
        AudioVideoModeAccess mode = modeRef.get();
        if (mode == null) return false;
        try {
            return mode.patch_isAudioMode();
        } catch (Exception ex) {
            Logger.printException(() -> "Apple Music player mode check failed", ex);
            return false;
        }
    }

    @Nullable private static ViewGroup findPlayerPage(View view) {
        for (ViewParent parent = view.getParent(); parent instanceof ViewGroup group; parent = group.getParent()) {
            if (group.getId() == PLAYER_PAGE_ID) return group;
        }
        return null;
    }

    private static View childUnder(ViewGroup ancestor, View descendant) {
        View child = descendant;
        while (child.getParent() != ancestor) {
            ViewParent parent = child.getParent();
            if (!(parent instanceof ViewGroup group)) return descendant;
            child = group;
        }
        return child;
    }

    @SuppressLint("ViewConstructor")
    private static ImageView createBlurredBackdrop(ImageView thumbnail) {
        ImageView blurred = new ImageView(thumbnail.getContext());
        blurred.setScaleType(ImageView.ScaleType.CENTER_CROP);
        blurred.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        blurred.setClickable(false);
        blurred.setFocusable(false);
        blurred.setAlpha(0.82f);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            float radius = 26f * thumbnail.getResources().getDisplayMetrics().density;
            blurred.setRenderEffect(RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP));
        }
        return blurred;
    }

    /** Covers the player page while remaining a passive sibling below the native controls. */
    @SuppressLint("ViewConstructor")
    private static final class BackdropView extends ImageView implements ViewTreeObserver.OnPreDrawListener {
        private final ImageView thumbnail;
        private final ImageView blurredBackdrop;
        private final float originalAlpha;
        private final View thumbnailContainer;
        @Nullable private final Drawable originalContainerBackground;
        private final int originalContainerVisibility;
        @Nullable private List<ClipState> clipStates;
        @Nullable private Drawable sourceArt;
        private final GradientDrawable fade = makeFade();
        BackdropView(ImageView thumbnail, ImageView blurredBackdrop) {
            super(thumbnail.getContext());
            this.thumbnail = thumbnail;
            this.blurredBackdrop = blurredBackdrop;
            this.originalAlpha = thumbnail.getAlpha();
            this.thumbnailContainer = (View) thumbnail.getParent();
            this.originalContainerBackground = thumbnailContainer.getBackground();
            this.originalContainerVisibility = thumbnailContainer.getVisibility();
            // Keep the complete square/portrait cover visible. Center-crop here made it
            // look enlarged compared with the original thumbnail.
            // FIT_START keeps the entire source artwork at the top at its natural aspect
            // ratio while the view itself extends over the stock thumbnail's old slot.
            setScaleType(ScaleType.FIT_START);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            setClickable(false);
            setFocusable(false);
            // Keep the artwork edge-to-edge. Rounded clipping here leaves visible
            // cut-outs at the lower corners where it blends into the player.
            setClipToOutline(false);
            setForeground(fade);
            setAlpha(1f);
            getViewTreeObserver().addOnPreDrawListener(this);
        }

        private GradientDrawable makeFade() {
            GradientDrawable fade = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{0x00000000, 0x00000000, 0x88000000, 0xFF000000});
            fade.setGradientType(GradientDrawable.LINEAR_GRADIENT);
            fade.setGradientRadius(0f);
            fade.setGradientCenter(0.5f, 0.78f);
            return fade;
        }

        void updateMode(boolean audio) {
            boolean enabled = audio && Settings.APPLE_MUSIC_PLAYER.get();
            setVisibility(enabled ? VISIBLE : GONE);
            blurredBackdrop.setVisibility(enabled ? VISIBLE : GONE);
            thumbnail.setAlpha(enabled ? 0f : originalAlpha);
            if (enabled) hideOriginalThumbnailPanel();
            else {
                restoreOriginalThumbnailPanel();
                setParentClipping(true, null);
            }
            if (enabled) requestLayout();
        }

        void restoreThumbnail() {
            thumbnail.setAlpha(originalAlpha);
            restoreOriginalThumbnailPanel();
        }

        @Override public boolean onPreDraw() {
            try {
                if (!Settings.APPLE_MUSIC_PLAYER.get() || !isAudioMode()) {
                    setVisibility(GONE);
                    blurredBackdrop.setVisibility(GONE);
                    thumbnail.setAlpha(originalAlpha);
                    restoreOriginalThumbnailPanel();
                    setParentClipping(true, null);
                    return true;
                }
                Drawable art = thumbnail.getDrawable();
                if (sourceArt != art) {
                    sourceArt = art;
                    Drawable.ConstantState state = art == null ? null : art.getConstantState();
                    setImageDrawable(state == null ? art : state.newDrawable(getResources()).mutate());
                    blurredBackdrop.setImageDrawable(state == null ? art : state.newDrawable(getResources()).mutate());
                }
                ViewGroup page = findPlayerPage();
                if (page == null || page.getWidth() == 0 || page.getHeight() == 0
                        || page.getHeight() < page.getRootView().getHeight() * MIN_PLAYER_HEIGHT) {
                    setVisibility(GONE);
                    blurredBackdrop.setVisibility(GONE);
                    thumbnail.setAlpha(originalAlpha);
                    restoreOriginalThumbnailPanel();
                    setParentClipping(true, null);
                    return true;
                }

                View rootView = page.getRootView();
                if (!(rootView instanceof ViewGroup root)) return true;
                setParentClipping(false, root);
                if (!ensureHostedBy(page)) return true;
                hideOriginalThumbnailPanel();
                setVisibility(VISIBLE);
                blurredBackdrop.setVisibility(VISIBLE);
                if (thumbnail.getAlpha() != 0f) thumbnail.setAlpha(0f);
                float aspectRatio = art != null && art.getIntrinsicWidth() > 0
                        && art.getIntrinsicHeight() > 0
                        ? (float) art.getIntrinsicHeight() / art.getIntrinsicWidth()
                        : 1f;
                int[] pageLocation = new int[2];
                int[] rootLocation = new int[2];
                page.getLocationInWindow(pageLocation);
                root.getLocationInWindow(rootLocation);
                int pageTopInRoot = pageLocation[1] - rootLocation[1];
                int overlayHeight = Math.max(1, root.getHeight() - pageTopInRoot);
                int artworkHeight = Math.max(1, Math.min(
                        Math.round(page.getWidth() * aspectRatio), overlayHeight));
                // The stock thumbnail slot starts just below player_page on this layout.
                // Continue the artwork and its fade to the bottom of the player window.
                positionInPage(this, page, overlayHeight);
                positionInPage(blurredBackdrop, page, overlayHeight);
                int backgroundColor = resolvePageBackground(page);
                updateFade(backgroundColor, artworkHeight, overlayHeight);
                updateBlurFade(backgroundColor, artworkHeight, overlayHeight);
            } catch (Exception ex) {
                Logger.printException(() -> "Apple Music player backdrop draw failed", ex);
            }
            return true;
        }

        @Nullable private ViewGroup findPlayerPage() {
            for (ViewParent parent = getParent(); parent instanceof ViewGroup group; parent = group.getParent()) {
                if (group.getId() == PLAYER_PAGE_ID) {
                    View mini = group.findViewById(MINI_PLAYER_ID);
                    if (mini != null && mini.isShown() && mini.getHeight() > 0 && mini.getAlpha() >= 0.85f) {
                        return null;
                    }
                    return group;
                }
            }
            return null;
        }

        private boolean ensureHostedBy(ViewGroup page) {
            if (getParent() == page && blurredBackdrop.getParent() == page) return true;
            if (!(getParent() instanceof ViewGroup oldParent)
                    || !(blurredBackdrop.getParent() instanceof ViewGroup oldBlurParent)) return false;

            getViewTreeObserver().removeOnPreDrawListener(this);
            oldParent.removeView(this);
            oldBlurParent.removeView(blurredBackdrop);
            View anchor = childUnder(page, thumbnail);
            int index = page.indexOfChild(anchor) + 1;
            page.addView(blurredBackdrop, index, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            page.addView(this, index + 1, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            getViewTreeObserver().addOnPreDrawListener(this);
            return false;
        }

        private int resolvePageBackground(ViewGroup page) {
            Drawable background = page.getBackground();
            return background instanceof ColorDrawable color ? color.getColor() : Color.rgb(15, 15, 15);
        }

        /** Hide the stock art slot; its opaque backing may be painted by the container itself. */
        private void hideOriginalThumbnailPanel() {
            if (thumbnailContainer != getParent()) {
                thumbnailContainer.setVisibility(View.INVISIBLE);
            }
            if (thumbnailContainer.getBackground() != null) thumbnailContainer.setBackground(null);
        }

        private void restoreOriginalThumbnailPanel() {
            if (thumbnailContainer.getBackground() != originalContainerBackground) {
                thumbnailContainer.setBackground(originalContainerBackground);
            }
            if (thumbnailContainer.getVisibility() != originalContainerVisibility) {
                thumbnailContainer.setVisibility(originalContainerVisibility);
            }
        }

        private void updateFade(int color, int artworkHeight, int pageHeight) {
            float artEnd = Math.min(1f, (float) artworkHeight / Math.max(1, pageHeight));
            float fadeStart = artEnd * 0.58f;
            float fadeMiddle = Math.min(0.96f, Math.max(fadeStart + 0.01f, artEnd + 0.20f));
            fade.setColors(new int[]{0x00000000, withAlpha(color, 0.10f),
                    withAlpha(color, 0.76f), color},
                    new float[]{0f, fadeStart, fadeMiddle, 1f});
            invalidate();
        }

        private void updateBlurFade(int color, int artworkHeight, int pageHeight) {
            float artEnd = Math.min(1f, (float) artworkHeight / Math.max(1, pageHeight));
            float[] positions = {0f, artEnd * 0.58f, artEnd, 1f};
            int[] colors = {0x00000000, withAlpha(color, 0.34f), color, color};
            Drawable current = blurredBackdrop.getForeground();
            if (current instanceof GradientDrawable gradient) {
                gradient.setColors(colors, positions);
            } else {
                GradientDrawable gradient = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                        colors);
                gradient.setColors(colors, positions);
                blurredBackdrop.setForeground(gradient);
            }
        }

        private void positionInPage(View view, ViewGroup page, int height) {
            ViewGroup.LayoutParams params = view.getLayoutParams();
            if (params.width != page.getWidth() || params.height != height) {
                params.width = page.getWidth();
                params.height = height;
                view.setLayoutParams(params);
            }
            int[] pagePos = new int[2];
            int[] parentPos = new int[2];
            page.getLocationInWindow(pagePos);
            ((View) view.getParent()).getLocationInWindow(parentPos);
            view.setTranslationX(pagePos[0] - parentPos[0] - view.getLeft());
            view.setTranslationY(pagePos[1] - parentPos[1] - view.getTop());
        }

        private int withAlpha(int color, float alpha) {
            return Color.argb(Math.round(255 * alpha), Color.red(color), Color.green(color), Color.blue(color));
        }

        private void setParentClipping(boolean clip, @Nullable ViewGroup page) {
            if (clip) {
                List<ClipState> states = clipStates;
                if (states == null) return;
                clipStates = null;
                for (ClipState state : states) {
                    state.group().setClipChildren(state.clipChildren());
                    state.group().setClipToPadding(state.clipToPadding());
                    state.group().setClipToOutline(state.clipToOutline());
                }
                return;
            }

            if (clipStates != null || page == null) return;
            List<ClipState> states = new ArrayList<>();
            for (ViewParent parent = getParent(); parent instanceof ViewGroup group; parent = group.getParent()) {
                states.add(new ClipState(group, group.getClipChildren(), group.getClipToPadding(),
                        group.getClipToOutline()));
                group.setClipChildren(false);
                group.setClipToPadding(false);
                group.setClipToOutline(false);
                if (group == page) break;
            }
            clipStates = states;
        }

    }
}
