package com.tonikelope.coronaupdater;

import java.awt.*;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.text.NumberFormat;
import java.util.Locale;
import javax.swing.*;

/** Compact handoff window using the table's colours and the game typeface. */
final class UpdateCard extends JPanel {
    static final Color BACKGROUND = new Color(0x0c192a);
    private static final Color CYAN = new Color(0x39d6ff);
    private static final int WIDTH = 420;
    private static final int MARGIN = 28;
    private final JLabel status = new JLabel();
    private final JLabel percent = new JLabel("", SwingConstants.RIGHT);
    private final Track track = new Track();
    private final Font font;
    private final NumberFormat format;

    UpdateCard(UpdateText strings, ImageIcon mod) {
        setLayout(null);
        setOpaque(false);
        format = NumberFormat.getPercentInstance(Locale.forLanguageTag(strings.language()));
        font = Helpers.createAndRegisterFont(getClass().getResourceAsStream("/fonts/McLaren-Regular.ttf"));
        ImageIcon brand = new ImageIcon(getClass().getResource("/images/corona_poker_splash.png"));
        int logoBottom = logo(brand, 24, 246, 145);
        int extra = mod != null ? logo(mod, logoBottom + 12, 210, 72) - logoBottom : 0;
        int line = logoBottom + extra + 24;
        status.setForeground(new Color(0xf4f7ff));
        percent.setForeground(CYAN);
        percent.setBounds(WIDTH - MARGIN - 72, line, 72, 32);
        track.setBounds(MARGIN, line + 42, WIDTH - 2 * MARGIN, 8);
        status.setBounds(MARGIN, line, WIDTH - 2 * MARGIN, 32);
        add(status);
        add(percent);
        add(track);
        setPreferredSize(new Dimension(WIDTH, line + 50 + 29));
    }

    private int logo(ImageIcon icon, int y, int maxWidth, int maxHeight) {
        if (icon.getIconWidth() <= 0 || icon.getIconHeight() <= 0) return y;
        double scale = Math.min(1, Math.min((double) maxWidth / icon.getIconWidth(),
                (double) maxHeight / icon.getIconHeight()));
        int w = (int) Math.round(icon.getIconWidth() * scale);
        int h = (int) Math.round(icon.getIconHeight() * scale);
        if (w == 0 || h == 0) return y;
        BufferedImage image = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB_PRE);
        Graphics2D g = image.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.drawImage(icon.getImage(), 0, 0, w, h, null);
        } finally {
            g.dispose();
        }
        JLabel label = new JLabel(new ImageIcon(image));
        label.setBounds((WIDTH - w) / 2, y, w, h);
        add(label);
        return y + h;
    }

    void phase(String message) {
        status.setText(message);
        progress(-1);
    }

    void progress(int value) {
        boolean busy = value < 0;
        percent.setText(busy ? "" : format.format(value / 100.0));
        percent.setFont(fit(percent.getText(), 72));
        int available = WIDTH - 2 * MARGIN - (busy ? 0 : 80);
        if (status.getWidth() != available || busy) {
            status.setSize(available, 32);
            status.setFont(fit(status.getText(), available));
        }
        track.progress(value);
        getAccessibleContext().setAccessibleName(status.getText() + " " + percent.getText());
    }

    Font fit(String text, int width) {
        Font base = font;
        if (base == null || base.canDisplayUpTo(text) >= 0) base = new Font(Font.DIALOG, Font.PLAIN, 16);
        if (base.canDisplayUpTo(text) >= 0) {
            for (Font candidate : GraphicsEnvironment.getLocalGraphicsEnvironment().getAllFonts()) {
                if (candidate.canDisplayUpTo(text) < 0) {
                    base = candidate;
                    break;
                }
            }
        }
        Font result = base.deriveFont(17f);
        int actual = getFontMetrics(result).stringWidth(text);
        return actual <= width ? result : result.deriveFont(Math.max(11f, 16.9f * width / actual));
    }

    @Override protected void paintComponent(Graphics graphics) {
        Graphics2D g = (Graphics2D) graphics.create();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setPaint(new GradientPaint(0, 0, new Color(0x182b44), 0, getHeight(), BACKGROUND));
            g.fillRect(0, 0, getWidth(), getHeight());
            g.setColor(new Color(0x385471));
            g.draw(new RoundRectangle2D.Float(.5f, .5f, getWidth() - 1f, getHeight() - 1f,
                    RoundedContentPane.ARC, RoundedContentPane.ARC));
        } finally {
            g.dispose();
        }
    }

    private static final class Track extends JComponent {
        private int progress = -1;
        private final Timer timer = new Timer(16, event -> repaint());
        private long start = System.nanoTime();

        void progress(int value) {
            if (value < 0 && progress >= 0) start = System.nanoTime();
            progress = value;
            if (value < 0 && isShowing()) timer.start();
            else timer.stop();
            repaint();
        }

        Track() {
            addHierarchyListener(event -> {
                if ((event.getChangeFlags() & java.awt.event.HierarchyEvent.SHOWING_CHANGED) != 0) {
                    progress(progress);
                }
            });
        }

        @Override public void removeNotify() {
            timer.stop();
            super.removeNotify();
        }

        @Override protected void paintComponent(Graphics graphics) {
            Graphics2D g = (Graphics2D) graphics.create();
            try {
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                float w = getWidth(), h = getHeight();
                g.setColor(new Color(0x31445f));
                g.fill(new RoundRectangle2D.Float(0, 0, w, h, h, h));
                double phase = (System.nanoTime() - start) * 1e-9 * Math.PI * 1.04;
                float width = progress < 0 ? .29f * w : w * progress / 100f;
                float x = progress < 0 ? (w - width) * (float) (.5 - .5 * Math.cos(phase)) : 0f;
                g.setPaint(new GradientPaint(x, 0, new Color(0x02accd), x + width, 0, CYAN));
                g.fill(new RoundRectangle2D.Float(x, 0, width, h, h, h));
            } finally {
                g.dispose();
            }
        }
    }
}
