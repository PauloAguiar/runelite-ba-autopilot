package com.bautopilot.baautopilot.ui.kit;

import static org.junit.Assert.assertTrue;

import com.bautopilot.baautopilot.ui.kit.components.StyledComboBox;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import javax.swing.SwingUtilities;
import org.junit.Test;

/**
 * The dropdown's border shows on all four sides at fractional display scaling too (reported
 * 2026-12-17 at 125%: the bottom line was missing).
 */
public class StyledComboBoxTest
{
	@Test
	public void theBorderIsDrawnOnEverySideAtFractionalScales() throws Exception
	{
		SwingUtilities.invokeAndWait(() ->
		{
			for (double scale : new double[]{1.0, 1.25, 1.5, 1.75, 2.0})
			{
				StyledComboBox<String> box = new StyledComboBox<>(new String[]{"One", "Two"});
				box.setSize(200, 26);
				box.doLayout();
				// On screen the component is clipped to whole device pixels: 26 units at 125% is 32.5,
				// so only 32 rows are its own
				int w = (int) Math.floor(200 * scale), h = (int) Math.floor(26 * scale);
				BufferedImage image = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
				Graphics2D g = image.createGraphics();
				g.setClip(0, 0, w, h);
				g.scale(scale, scale);
				box.paint(g);
				g.dispose();
				int mid = w / 2, center = h / 2;
				assertTrue("top at " + scale, edge(image, mid, 0, 0, 1));
				assertTrue("bottom at " + scale, edge(image, mid, h - 1, 0, -1));
				assertTrue("left at " + scale, edge(image, 0, center, 1, 0));
				assertTrue("right at " + scale, edge(image, w - 1, center, -1, 0));
			}
		});
	}

	/** A border-coloured pixel within the two device pixels at an edge. */
	private static boolean edge(BufferedImage image, int x, int y, int dx, int dy)
	{
		for (int i = 0; i < 2; i++)
		{
			Color c = new Color(image.getRGB(x + i * dx, y + i * dy), true);
			if (c.getAlpha() > 200 && distance(c, Style.BORDER) < 40)
			{
				return true;
			}
		}
		return false;
	}

	private static int distance(Color a, Color b)
	{
		return Math.abs(a.getRed() - b.getRed()) + Math.abs(a.getGreen() - b.getGreen()) + Math.abs(a.getBlue() - b.getBlue());
	}
}
