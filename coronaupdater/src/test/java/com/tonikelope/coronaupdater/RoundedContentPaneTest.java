package com.tonikelope.coronaupdater;

import static org.junit.Assert.*;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import javax.swing.JLabel;
import javax.swing.SwingUtilities;
import org.junit.Test;

public class RoundedContentPaneTest {
    @Test public void opaqueStatusChangesKeepAllFourCornersAndTheSoftEdge() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            RoundedContentPane panel = new RoundedContentPane();
            assertTrue("Child repaints must pass through the mask", panel.isPaintingOrigin());
            panel.setLayout(null);
            JLabel status = new JLabel("ACTUALIZANDO A >>> 28.29");
            status.setBackground(Color.WHITE);
            status.setOpaque(true);
            panel.add(status);
            for (int height : new int[]{301, 438, 301}) {
                int w = 400;
                panel.setSize(w, height);
                status.setBounds(0, height - 27, w, 27);
                BufferedImage image = new BufferedImage(w, height, BufferedImage.TYPE_INT_ARGB);
                Graphics2D g = image.createGraphics();
                try {
                    panel.paint(g);
                    int[] initial = image.getRGB(0, 0, w, height, null, 0, w);
                    assertTrue(java.util.Arrays.stream(initial).anyMatch(p -> (p >>> 24) > 0 && (p >>> 24) < 255));
                    g.setClip(status.getBounds());
                    for (String message : new String[]{"COMPROBANDO EL ARRANQUE", "CHECKING GAME STARTUP",
                            "UPDATING MOD TO >>> 3", "ACTUALIZANDO A >>> 28.29"}) {
                        status.setText(message);
                        panel.paint(g);
                        for (int x : new int[]{0, w - 1}) for (int y : new int[]{0, height - 1}) {
                            assertEquals(0, image.getRGB(x, y) >>> 24);
                        }
                        for (int y = height - 20; y < height; y++) for (int x = 0; x < w; x++) {
                            assertEquals(initial[w * y + x] >>> 24, image.getRGB(x, y) >>> 24);
                        }
                    }
                } finally {
                    g.dispose();
                }
            }
        });
    }
}
