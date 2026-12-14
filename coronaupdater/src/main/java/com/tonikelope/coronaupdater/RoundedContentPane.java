package com.tonikelope.coronaupdater;

import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import javax.swing.JPanel;

/** Keeps the entire card, including incremental Swing repaints, inside one soft edge. */
final class RoundedContentPane extends JPanel {
    static final int ARC = 30;
    private BufferedImage content;
    private BufferedImage mask;

    RoundedContentPane() {
        setOpaque(false);
    }

    @Override
    protected boolean isPaintingOrigin() {
        // An opaque label would otherwise repaint its rectangular background
        // directly into the transparent window when its text changes.
        return true;
    }

    @Override
    public void paint(Graphics graphics) {
        int width = getWidth(), height = getHeight();
        if (width <= 0 || height <= 0) return;
        if (content == null || width != content.getWidth() || height != content.getHeight()) {
            content = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB_PRE);
            mask = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB_PRE);
            Graphics2D shape = mask.createGraphics();
            try {
                shape.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                shape.setColor(Color.WHITE);
                shape.fill(new RoundRectangle2D.Float(0, 0, width, height, ARC, ARC));
            } finally {
                shape.dispose();
            }
        }
        Graphics2D layer = content.createGraphics();
        try {
            layer.setClip(graphics.getClip());
            layer.setColor(UpdateCard.BACKGROUND);
            layer.fillRect(0, 0, width, height);
            super.paint(layer);
            layer.setComposite(AlphaComposite.DstIn);
            layer.drawImage(mask, 0, 0, null);
        } finally {
            layer.dispose();
        }
        Graphics2D target = (Graphics2D) graphics.create();
        try {
            // Replace the previous alpha at the edge, including fully transparent pixels.
            target.setComposite(AlphaComposite.Src);
            target.drawImage(content, 0, 0, null);
        } finally {
            target.dispose();
        }
    }
}
