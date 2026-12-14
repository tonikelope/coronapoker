/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.Input;
import com.badlogic.gdx.InputAdapter;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.Cursor;
import com.badlogic.gdx.graphics.GL20;
import com.badlogic.gdx.graphics.Pixmap;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.g2d.BitmapFont;
import com.badlogic.gdx.graphics.g2d.GlyphLayout;
import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.badlogic.gdx.graphics.glutils.ShapeRenderer;
import com.badlogic.gdx.math.Rectangle;
import com.badlogic.gdx.math.Vector2;
import com.badlogic.gdx.utils.Align;
import com.badlogic.gdx.utils.viewport.Viewport;
import com.google.zxing.common.BitMatrix;
import com.tonikelope.coronapoker.DebugLog;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/** Modal log share flow hosted by the screen that owns its input. */
final class GdxDebugShareDialog extends InputAdapter {

    private static final String KEY = "gdx.debug_share.";
    private static final Color CYAN = new Color(GdxSettingsStyle.CYAN_RGBA);
    private static final Color CYAN_DARK = new Color(0x176b83ff);
    private static final Color GOLD = new Color(GdxSettingsStyle.GOLD_RGBA);
    private static final Color ORANGE = new Color(0xff982cff);

    private enum Stage { PREPARING, QR, FAILED }
    private enum Action { NONE, PRIMARY, CANCEL }

    private record Prepared(GdxDebugShareServer server, BitMatrix code, String error) {
    }

    record Content(String snapshot, GdxDebugShareServer.LogKind kind) {
    }

    private final Rectangle launcher = new Rectangle();
    private final Rectangle panel = new Rectangle();
    private final Rectangle titleBounds = new Rectangle();
    private final Rectangle messageBounds = new Rectangle();
    private final Rectangle primary = new Rectangle();
    private final Rectangle cancel = new Rectangle();
    private final Vector2 pointer = new Vector2();
    private final GlyphLayout glyph = new GlyphLayout();
    private final GdxPointerHold press = new GdxPointerHold();
    private final GdxDialogSlide slide = new GdxDialogSlide();
    private final GdxCrispButtonText.Result fitted = new GdxCrispButtonText.Result();
    private final Runnable playOpenSound;
    private Viewport viewport;
    private GdxDialogSlide.Direction slideDirection;
    private Stage stage;
    private Action pressed = Action.NONE;
    private Action focused = Action.CANCEL;
    private boolean keyboardFocus;
    private boolean consumedDismissal;
    private boolean closeOnUpdate;
    private float primaryHover;
    private float cancelHover;
    private Supplier<Content> source;
    private Content content;
    private long seconds;
    private String error;
    private GdxGameText text;
    private CompletableFuture<Prepared> pending;
    private GdxDebugShareServer server;
    private Texture qr;
    private Texture icons;

    GdxDebugShareDialog(Runnable playOpenSound) {
        this.playOpenSound = playOpenSound;
    }

    void open(Viewport viewport, GdxGameText text, Rectangle launcher,
            GdxDialogSlide.Direction direction) {
        open(viewport, text, launcher, direction, GdxDebugShareDialog::debugContent);
    }

    void open(Viewport viewport, GdxGameText text, Rectangle launcher,
            GdxDialogSlide.Direction direction, Supplier<Content> source) {
        if (isOpen()) return;
        this.viewport = viewport;
        this.text = text;
        this.source = source;
        content = source.get();
        this.launcher.set(launcher);
        slideDirection = direction;
        prepare();
        slide.update(this, 0f, slideDirection);
        playOpenSound.run();
    }

    private static Content debugContent() {
        return new Content(DebugLog.snapshot(), GdxDebugShareServer.LogKind.DEBUG);
    }

    boolean isOpen() {
        return stage != null;
    }

    private void prepare() {
        stage = Stage.PREPARING;
        focused = Action.CANCEL;
        layout();
        Content shared = content;
        GdxGameText language = new GdxGameText(text.language());
        pending = CompletableFuture.supplyAsync(() -> {
            GdxDebugShareServer session = null;
            try {
                var address = GdxDebugShareServer.localAddress();
                if (address == null) return new Prepared(null, null, "no_network");
                session = new GdxDebugShareServer(address, shared.snapshot(), language,
                        GdxDebugShareServer.LIFETIME, shared.kind());
                return new Prepared(session, session.qrCode(), null);
            } catch (Exception | LinkageError unavailable) {
                if (session != null) session.close();
                return new Prepared(null, null, "unavailable");
            }
        });
    }

    void update(float delta) {
        if (!isOpen()) return;
        if (closeOnUpdate) {
            close();
            return;
        }
        slide.update(this, delta, slideDirection);
        if (!isOpen() || slide.closing() || press.active()) return;
        if (pending != null && pending.isDone()) {
            Prepared prepared = pending.join();
            pending = null;
            if (prepared.error() != null) {
                fail(prepared.error());
                return;
            }
            server = prepared.server();
            qr = qrTexture(prepared.code());
            stage = Stage.QR;
        }
        if (stage == Stage.QR) {
            seconds = server.remainingSeconds();
            if (seconds == 0) fail("expired");
        }
    }

    private void fail(String error) {
        releaseSession();
        this.error = error;
        stage = Stage.FAILED;
        focused = Action.PRIMARY;
    }

    private void requestClose() {
        consumedDismissal = true;
        stopSharing();
        if (!slide.deferClose(this, this::close)) closeOnUpdate = true;
    }

    private boolean closing() {
        return closeOnUpdate || slide.closing();
    }

    boolean blocksPolledInput() {
        boolean blocked = isOpen() || consumedDismissal;
        consumedDismissal = false;
        return blocked;
    }

    void close() {
        if (!isOpen()) return;
        slide.update(null, 0f, GdxDialogSlide.Direction.OFF);
        stage = null;
        source = null;
        content = null;
        error = null;
        press.clear();
        pressed = Action.NONE;
        focused = Action.CANCEL;
        keyboardFocus = false;
        closeOnUpdate = false;
        primaryHover = 0f;
        cancelHover = 0f;
        releaseSession();
        viewport = null;
        text = null;
    }

    private void stopSharing() {
        if (pending != null) {
            pending.thenAccept(prepared -> {
                if (prepared.server() != null) prepared.server().close();
            });
            pending = null;
        }
        if (server != null) {
            server.close();
            server = null;
        }
    }

    void dispose() {
        close();
        if (icons != null) {
            icons.dispose();
            icons = null;
        }
    }

    private void releaseSession() {
        stopSharing();
        if (qr != null) {
            qr.dispose();
            qr = null;
        }
    }

    private static Texture qrTexture(BitMatrix code) {
        Pixmap pixels = new Pixmap(code.getWidth(), code.getHeight(), Pixmap.Format.RGB888);
        try {
            pixels.setColor(Color.WHITE);
            pixels.fill();
            pixels.setColor(Color.BLACK);
            for (int y = 0; y < code.getHeight(); y++) {
                for (int x = 0; x < code.getWidth(); x++) {
                    if (code.get(x, y)) pixels.drawPixel(x, y);
                }
            }
            Texture texture = new Texture(pixels);
            texture.setFilter(Texture.TextureFilter.Nearest, Texture.TextureFilter.Nearest);
            return texture;
        } finally {
            pixels.dispose();
        }
    }

    private void layout() {
        float cx = viewport.getWorldWidth() / 2f;
        float cy = viewport.getWorldHeight() / 2f;
        if (stage == Stage.QR) {
            panel.set(cx - 470f, cy - 370f, 940f, 740f);
            titleBounds.set(panel.x + 40f, cy + 288f, panel.width - 80f, 50f);
            cancel.set(cx - 150f, cy - 344f, 300f, 75f);
            return;
        }
        var standard = GdxUiDialogStyle.confirmationLayout(viewport.getWorldWidth(), viewport.getWorldHeight());
        panel.set(standard.panel());
        titleBounds.set(standard.title());
        messageBounds.set(standard.message());
        primary.set(standard.positiveButton());
        cancel.set(standard.negativeButton());
        if (stage == Stage.PREPARING) cancel.x = cx - cancel.width / 2f;
    }

    void render(ShapeRenderer shapes, SpriteBatch batch, BitmapFont title, BitmapFont body,
            GdxCrispButtonText.FontTiers buttonFonts) {
        if (!isOpen()) return;
        layout();
        viewport.apply();
        shapes.setProjectionMatrix(viewport.getCamera().combined);
        batch.setProjectionMatrix(viewport.getCamera().combined);
        if (icons == null) {
            icons = new Texture(Gdx.files.internal("debug-share/icons.png"));
            icons.setFilter(Texture.TextureFilter.Linear, Texture.TextureFilter.Linear);
        }
        float width = viewport.getWorldWidth();
        float height = viewport.getWorldHeight();
        float cx = width / 2f;
        float cy = height / 2f;
        String network = tr("same_network");
        glyph.setText(body, network);
        float networkWidth = glyph.width + 222f;
        float networkLeft = cx - networkWidth / 2f;
        Action hover = slide.moving() ? Action.NONE : actionAt(Gdx.input.getX(), Gdx.input.getY());
        Action highlight = keyboardFocus && !slide.moving() ? focused : hover;
        float hoverStep = GdxAnimationClock.hoverBlend(Gdx.graphics.getDeltaTime());
        primaryHover += ((highlight == Action.PRIMARY ? 1f : 0f) - primaryHover) * hoverStep;
        cancelHover += ((highlight == Action.CANCEL ? 1f : 0f) - cancelHover) * hoverStep;
        boolean moving = slide.begin(viewport, shapes, batch);
        try {
            drawChrome(shapes, cy, networkLeft, networkWidth);
            drawContent(batch, title, body, buttonFonts, width, cx, cy, networkLeft, network);
        } finally {
            if (moving) slide.end(viewport, shapes, batch);
        }
    }

    private void drawChrome(ShapeRenderer shapes, float cy, float networkLeft, float networkWidth) {
        Gdx.gl.glEnable(GL20.GL_BLEND);
        Gdx.gl.glBlendFunc(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA);
        shapes.begin(ShapeRenderer.ShapeType.Filled);
        GdxUiDialogStyle.drawPanel(shapes, panel.x, panel.y, panel.width, panel.height,
                stage == Stage.FAILED ? ORANGE : CYAN_DARK, 1f);
        if (stage == Stage.QR) {
            GdxUiDialogStyle.drawInset(shapes, networkLeft, cy - 244f, networkWidth, 59f, 1f);
            shapes.setColor(CYAN);
            shapes.rect(networkLeft + 63f, cy - 216f, 19f, 3f);
            shapes.rect(networkLeft + 131f, cy - 216f, 19f, 3f);
        }
        if (hasPrimary()) {
            button(shapes, primary, GdxUiButtonStyle.Tone.FEATURED, primaryHover, pressed == Action.PRIMARY);
        }
        button(shapes, cancel, GdxUiButtonStyle.Tone.NEUTRAL, cancelHover, pressed == Action.CANCEL);
        shapes.end();
    }

    private void drawContent(SpriteBatch batch, BitmapFont title, BitmapFont body,
            GdxCrispButtonText.FontTiers buttonFonts, float width, float cx, float cy,
            float networkLeft, String network) {
        batch.begin();
        String titleText;
        if (stage == Stage.PREPARING) {
            titleText = tr("preparing");
        } else if (content.kind() == GdxDebugShareServer.LogKind.GAME) {
            titleText = content.kind().title(text);
        } else {
            titleText = tr("heading");
        }
        boolean centered = stage == Stage.QR || stage == Stage.PREPARING;
        label(batch, title, text.uppercase(titleText), centered ? cx : titleBounds.x,
                titleBounds.y + titleBounds.height / 2f, centered, stage == Stage.FAILED ? ORANGE : GOLD);
        switch (stage) {
            case PREPARING -> { }
            case FAILED -> {
                message(batch, body, tr(error));
                buttonLabel(batch, buttonFonts, tr("retry"), primary, 0f, GdxUiButtonStyle.Tone.FEATURED);
            }
            case QR -> {
                float scale = (float) viewport.getScreenWidth() / width
                        * Gdx.graphics.getBackBufferWidth() / Gdx.graphics.getWidth();
                float module = Math.max(1f, (float) Math.floor(385f * scale / qr.getWidth()));
                float side = module * qr.getWidth() / scale;
                batch.draw(qr, GdxPixelText.snapX(cx - side / 2f, viewport),
                        GdxPixelText.snapY(cy + 85f - side / 2f, viewport), side, side);
                String clock = seconds / 60 + ":" + (seconds % 60 < 10 ? "0" : "") + seconds % 60;
                label(batch, title, tr("countdown", clock), cx, cy - 151f, true, CYAN);
                icon(batch, 1, networkLeft + 15f, cy - 237f, 46f, CYAN);
                icon(batch, 2, networkLeft + 83f, cy - 237f, 46f, GOLD);
                icon(batch, 3, networkLeft + 151f, cy - 237f, 46f, CYAN);
                label(batch, body, network, networkLeft + 205f, cy - 214f, false, Color.WHITE);
                icon(batch, 4, cancel.x + 24f, cancel.y + 21f, 32f, CYAN);
            }
        }
        buttonLabel(batch, buttonFonts, tr("cancel"), cancel, stage == Stage.QR ? 46f : 0f,
                GdxUiButtonStyle.Tone.NEUTRAL);
        batch.end();
    }

    private void message(SpriteBatch batch, BitmapFont font, String value) {
        GdxUiDialogStyle.layoutMessage(glyph, font, value, Color.WHITE, messageBounds.width,
                messageBounds.height, Align.left);
        GdxPixelText.draw(font, batch, glyph, messageBounds.x,
                messageBounds.y + (messageBounds.height + glyph.height) / 2f, viewport);
    }

    private void buttonLabel(SpriteBatch batch, GdxCrispButtonText.FontTiers fonts, String value,
            Rectangle bounds, float iconSpace, GdxUiButtonStyle.Tone tone) {
        GdxCrispButtonText.resolve(glyph, text.uppercase(value), bounds.width - iconSpace, fonts, fitted);
        label(batch, fitted.font(), fitted.text(), bounds.x + (bounds.width + iconSpace) / 2f,
                bounds.y + bounds.height / 2f, true, GdxUiButtonStyle.labelColor(tone, true));
    }

    private String tr(String key, Object... args) {
        return text.translate(KEY + key, args);
    }

    private void label(SpriteBatch batch, BitmapFont font, String value, float x, float centerY,
            boolean centered, Color color) {
        glyph.setText(font, value, Color.WHITE, 0f, Align.left, false);
        GdxPixelText.draw(font, batch, glyph, centered ? x - glyph.width / 2f : x,
                centerY + glyph.height / 2f, color, viewport);
    }

    private void icon(SpriteBatch batch, int index, float x, float y, float side, Color color) {
        batch.setColor(color);
        batch.draw(icons, x, y, side, side, index * 64, 0, 64, 64, false, false);
        batch.setColor(Color.WHITE);
    }

    private static void button(ShapeRenderer shapes, Rectangle bounds, GdxUiButtonStyle.Tone tone,
            float hover, boolean down) {
        GdxUiButtonStyle.draw(shapes, bounds.x, bounds.y, bounds.width, bounds.height,
                tone, true, hover, down, 1f);
    }

    private boolean hasPrimary() {
        return stage == Stage.FAILED;
    }

    Cursor.SystemCursor systemCursor() {
        int x = Gdx.input.getX();
        int y = Gdx.input.getY();
        boolean clickable = closing() ? overLauncher(x, y)
                : !slide.moving() && actionAt(x, y) != Action.NONE;
        return clickable ? Cursor.SystemCursor.Hand : Cursor.SystemCursor.Arrow;
    }

    private Action actionAt(int x, int y) {
        viewport.unproject(pointer.set(x, y));
        if (cancel.contains(pointer)) return Action.CANCEL;
        return hasPrimary() && primary.contains(pointer) ? Action.PRIMARY : Action.NONE;
    }

    private boolean overLauncher(int x, int y) {
        return launcher.contains(viewport.unproject(pointer.set(x, y)));
    }

    private void perform(Action action) {
        if (action == Action.CANCEL) requestClose();
        if (action == Action.PRIMARY && hasPrimary()) prepare();
    }

    @Override public boolean touchDown(int x, int y, int pointer, int button) {
        if (button != Input.Buttons.LEFT) return true;
        if (closing()) {
            if (overLauncher(x, y)) {
                Viewport ownerViewport = viewport;
                GdxGameText ownerText = text;
                Supplier<Content> ownerSource = source;
                close();
                open(ownerViewport, ownerText, launcher, slideDirection, ownerSource);
            }
        } else if (!slide.moving() && press.capture(pointer, button)) {
            keyboardFocus = false;
            pressed = actionAt(x, y);
        }
        return true;
    }

    @Override public boolean touchUp(int x, int y, int pointer, int button) {
        if (press.release(pointer, button)) {
            Action released = actionAt(x, y);
            Action action = pressed == released ? released : Action.NONE;
            pressed = Action.NONE;
            if (!closing() && !slide.moving()) perform(action);
        }
        return true;
    }

    @Override public boolean touchCancelled(int x, int y, int pointer, int button) {
        if (press.release(pointer, button)) pressed = Action.NONE;
        return true;
    }

    @Override public boolean mouseMoved(int x, int y) {
        keyboardFocus = false;
        return true;
    }

    @Override public boolean keyDown(int keycode) {
        if (!closing() && !slide.moving() && hasPrimary()) {
            switch (keycode) {
                case Input.Keys.TAB -> {
                    focused = focused == Action.PRIMARY ? Action.CANCEL : Action.PRIMARY;
                    keyboardFocus = true;
                }
                case Input.Keys.RIGHT, Input.Keys.UP -> {
                    focused = Action.PRIMARY;
                    keyboardFocus = true;
                }
                case Input.Keys.LEFT, Input.Keys.DOWN -> {
                    focused = Action.CANCEL;
                    keyboardFocus = true;
                }
                default -> { }
            }
        }
        return true;
    }

    @Override public boolean keyUp(int keycode) {
        if (closing()) return true;
        if (GdxDialogKeyboard.isCancel(keycode)) requestClose();
        else if (!slide.moving() && (GdxDialogKeyboard.isConfirm(keycode) || keycode == Input.Keys.SPACE)) {
            perform(focused);
        }
        return true;
    }
}
