package com.bautopilot.baautopilot.ui;

import com.bautopilot.baautopilot.ui.kit.components.CollapsibleSection;
import com.bautopilot.baautopilot.BaAutopilotConfig;
import com.bautopilot.baautopilot.model.Role;
import com.bautopilot.baautopilot.model.DefenderGuide;
import com.bautopilot.baautopilot.state.Snapshot;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;
import javax.swing.JLabel;
import javax.swing.JComboBox;
import javax.swing.JSpinner;
import javax.swing.SwingUtilities;
import org.junit.Test;
import static org.junit.Assert.*;

public class BaAutopilotPanelTest
{
	/** Every switch, dropdown and number shows its setting's config description, as RuneLite's config panel does. */
	@Test public void everySettingShowsItsConfigDescriptionAsATooltip() throws Exception
	{
		Map<String, String> descriptions = new java.util.HashMap<>();
		for (java.lang.reflect.Method m : BaAutopilotConfig.class.getMethods())
		{
			net.runelite.client.config.ConfigItem item = m.getAnnotation(net.runelite.client.config.ConfigItem.class);
			if (item != null) descriptions.put(item.keyName(), item.description());
		}
		SwingUtilities.invokeAndWait(() ->
		{
			BaAutopilotPanel panel = new BaAutopilotPanel();
			panel.setDescriptions(descriptions);
			for (String key : panel.settingKeys())
			{
				assertFalse(key, descriptions.getOrDefault(key, "").isEmpty());
				assertNotNull(key, ((javax.swing.JComponent) named(panel, key)).getToolTipText());
			}
			assertTrue(((javax.swing.JComponent) named(panel, "queenSingleLoads")).getToolTipText()
				.contains("Stand two tiles south of the hopper"));
			assertTrue(panel.settingKeys().contains("retreatBelow"));
		});
	}

	/** The 1-tick timing and the log count belong to multi-kills: they only show while it is on. */
	@Test public void multiKillOptionsOnlyShowWhileMultiKillsAreOn() throws Exception
	{
		SwingUtilities.invokeAndWait(() ->
		{
			BaAutopilotPanel panel = new BaAutopilotPanel();
			Component oneTick = named(panel, "defenderOneTick");
			Component logs = named(panel, "defenderOptimizeLogs");
			assertNotNull(oneTick);
			assertNotNull(logs);
			assertFalse(oneTick.isVisible());
			assertFalse(logs.isVisible());
			panel.setOptions(new BaAutopilotConfig() {
				public boolean defenderMultiKill() { return true; }
			});
			assertTrue(oneTick.isVisible());
			assertTrue(logs.isVisible());
			panel.setOptions(new BaAutopilotConfig() { });
			assertFalse(oneTick.isVisible());
			assertFalse(logs.isVisible());
		});
	}

	/** Each role shows its name, level and points; its options fold away until the header is clicked. */
	@Test public void roleOptionsStartFoldedUnderTheirHeader() throws Exception
	{
		SwingUtilities.invokeAndWait(() ->
		{
			BaAutopilotPanel panel = new BaAutopilotPanel();
			for (Role role : Role.values())
			{
				Component options = named(panel, role.name() + ".options");
				Component header = named(panel, role.name() + ".header");
				assertNotNull(options);
				assertFalse(role.name(), options.isVisible());
				// The level and points line sits in the header, outside the folded part
				Component progress = named(panel, role.name() + ".progress");
				assertTrue(SwingUtilities.isDescendingFrom(progress, header));
				assertFalse(SwingUtilities.isDescendingFrom(progress, (Container) options));
				for (java.awt.event.MouseListener l : header.getMouseListeners())
				{
					l.mousePressed(new java.awt.event.MouseEvent(header, java.awt.event.MouseEvent.MOUSE_PRESSED, 0, 0, 1, 1, 1, false));
				}
				assertTrue(role.name(), options.isVisible());
			}
		});
	}

	/** Which role cards are open is saved with the settings and restored from them. */
	@Test public void openRoleCardsAreSavedAndRestored() throws Exception
	{
		SwingUtilities.invokeAndWait(() ->
		{
			BaAutopilotPanel panel = new BaAutopilotPanel();
			List<String> writes = new ArrayList<>();
			panel.setOnOption((key, value) -> writes.add(key + "=" + value));
			for (Role role : new Role[]{Role.DEFENDER, Role.HEALER})
			{
				Component header = named(panel, role.name() + ".header");
				for (java.awt.event.MouseListener l : header.getMouseListeners())
				{
					l.mousePressed(new java.awt.event.MouseEvent(header, java.awt.event.MouseEvent.MOUSE_PRESSED, 0, 0, 1, 1, 1, false));
				}
			}
			assertEquals("openRoles=DEFENDER", writes.get(0));
			assertEquals(2, writes.size());
			assertTrue(writes.get(1).contains("DEFENDER") && writes.get(1).contains("HEALER"));
			// A fresh panel given the saved setting opens the same cards, without writing back.
			BaAutopilotPanel restored = new BaAutopilotPanel();
			List<String> none = new ArrayList<>();
			restored.setOnOption((key, value) -> none.add(key));
			restored.setOptions(new BaAutopilotConfig() {
				public String openRoles() { return "DEFENDER,HEALER"; }
			});
			assertTrue(named(restored, "DEFENDER.options").isVisible());
			assertTrue(named(restored, "HEALER.options").isVisible());
			assertFalse(named(restored, "ATTACKER.options").isVisible());
			assertTrue(none.isEmpty());
		});
	}

	@Test public void defenderDropdownDefaultsToSafetyFirstAndOffersNoSafetyVariants() throws Exception
	{
		SwingUtilities.invokeAndWait(() ->
		{
			BaAutopilotPanel panel = new BaAutopilotPanel();
			panel.setOptions(new BaAutopilotConfig() { });
			JComboBox<?> guide = (JComboBox<?>) named(panel, "defenderGuide");
			assertEquals(DefenderGuide.WIKI, guide.getSelectedItem());
			assertEquals(4, guide.getItemCount());
			assertNull(named(panel, "safetyBait"));
			List<String> writes = new ArrayList<>();
			panel.setOnOption((key, value) -> writes.add(key + "=" + ((DefenderGuide) value).name()));
			guide.setSelectedItem(DefenderGuide.WIKI_NO_SAFETY);
			assertEquals(List.of("defenderGuide=WIKI_NO_SAFETY"), writes);
			panel.setOptions(new BaAutopilotConfig() {
				public DefenderGuide defenderGuide() { return DefenderGuide.GAU_CHO_NO_SAFETY; }
			});
			assertEquals(DefenderGuide.GAU_CHO_NO_SAFETY, guide.getSelectedItem());
			assertEquals(1, writes.size());
		});
	}
	@Test public void defenderMultikillsAreOffInsideTheCollapsedAdvancedOptions() throws Exception
	{
		SwingUtilities.invokeAndWait(() ->
		{
			BaAutopilotPanel panel = new BaAutopilotPanel();
			javax.swing.AbstractButton multi = (javax.swing.AbstractButton) named(panel, "defenderMultiKill");
			assertNotNull(multi);
			assertFalse(multi.isSelected());
			CollapsibleSection advanced = (CollapsibleSection) named(panel, "DEFENDER.advanced");
			assertFalse(advanced.getComponent(1).isVisible());
			assertTrue(SwingUtilities.isDescendingFrom(multi, advanced));
			List<String> writes = new ArrayList<>();
			panel.setOnOption((key, value) -> writes.add(key + "=" + value));
			advanced.setExpanded(true);
			multi.doClick();
			assertEquals(List.of("defenderMultiKill=true"), writes);
		});
	}
	@Test public void configurationRefreshDoesNotWriteBackButEditingTheEggCountDoes() throws Exception
	{
		SwingUtilities.invokeAndWait(() ->
		{
			BaAutopilotPanel panel = new BaAutopilotPanel();
			List<String> writes = new ArrayList<>();
			panel.setOnOption((key, value) -> writes.add(key + "=" + value));
			panel.setOptions(new BaAutopilotConfig() {
				public int queenEggBatch() { return 3; }
				public int queenEggBuffer() { return 0; }
				public int collectorLoadAt() { return 15; }
				public boolean queenSingleLoads() { return false; }
			});
			assertTrue(writes.toString(), writes.isEmpty());
			assertEquals(3, ((JSpinner) named(panel, "queenEggBatch")).getValue());
			assertEquals(0, ((JSpinner) named(panel, "queenEggBuffer")).getValue());
			assertEquals(15, ((JSpinner) named(panel, "collectorLoadAt")).getValue());
			((JSpinner) named(panel, "queenEggBatch")).setValue(6);
			((JSpinner) named(panel, "queenEggBuffer")).setValue(2);
			assertEquals(List.of("queenEggBatch=6", "queenEggBuffer=2"), writes);
		});
	}

	@Test public void advancedOptionsStartCollapsedAndRefreshKeepsTheUsersExpansion() throws Exception
	{
		SwingUtilities.invokeAndWait(() ->
		{
			BaAutopilotPanel panel = new BaAutopilotPanel();
			for (Role role : Role.values())
			{
				assertNotNull(named(panel, role.name() + ".settings"));
				assertFalse(((CollapsibleSection) named(panel, role.name() + ".advanced")).getComponent(1).isVisible());
			}
			assertFalse(((CollapsibleSection) named(panel, "general.advanced")).getComponent(1).isVisible());
			CollapsibleSection collector = (CollapsibleSection) named(panel, "COLLECTOR.advanced");
			collector.setExpanded(true);
			panel.setOptions(new BaAutopilotConfig() { });
			panel.updateProgress(Snapshot.builder().build());
			assertTrue(collector.getComponent(1).isVisible());
		});
	}

	@Test public void progressUsesObservedLevelsAndHonourPointsAndClearsMissingData() throws Exception
	{
		SwingUtilities.invokeAndWait(() ->
		{
			BaAutopilotPanel panel = new BaAutopilotPanel();
			panel.updateProgress(Snapshot.builder().roleLevels(Map.of(Role.HEALER, 3)).rolePoints(Map.of(Role.HEALER, 1200)).build());
			assertEquals("Level 3 · 1,200 Honour points", ((JLabel) named(panel, "HEALER.progress")).getText());
			assertEquals("Level — · — Honour points", ((JLabel) named(panel, "COLLECTOR.progress")).getText());
			panel.updateProgress(null);
			assertEquals("Level — · — Honour points", ((JLabel) named(panel, "HEALER.progress")).getText());
		});
	}

	@Test public void availablePointsAreShownEvenIfTheRoleLevelIsNotKnownYet() throws Exception
	{
		SwingUtilities.invokeAndWait(() ->
		{
			BaAutopilotPanel panel = new BaAutopilotPanel();
			panel.updateProgress(Snapshot.builder().rolePoints(Map.of(Role.HEALER, 1200, Role.DEFENDER, 0)).build());
			assertEquals("Level — · 1,200 Honour points", ((JLabel) named(panel, "HEALER.progress")).getText());
			assertEquals("Level — · 0 Honour points", ((JLabel) named(panel, "DEFENDER.progress")).getText());
		});
	}

	private static Component named(Container root, String name)
	{
		for (Component child : root.getComponents())
		{
			if (name.equals(child.getName())) return child;
			if (child instanceof Container)
			{
				Component found = named((Container) child, name);
				if (found != null) return found;
			}
		}
		return null;
	}

	/** Paint the real Swing view without opening or restarting the game client. */
	public static void main(String[] args) throws Exception
	{
		net.runelite.client.ui.laf.RuneLiteLAF.setup();
		Path directory = Path.of("build/reports/role-settings");
		Files.createDirectories(directory);
		SwingUtilities.invokeAndWait(() ->
		{
			try
			{
				BaAutopilotPanel panel = new BaAutopilotPanel();
				panel.updateProgress(Snapshot.builder()
					.roleLevels(Map.of(Role.ATTACKER, 3, Role.DEFENDER, 4, Role.COLLECTOR, 2, Role.HEALER, 3))
					.rolePoints(Map.of(Role.ATTACKER, 120, Role.DEFENDER, 340, Role.COLLECTOR, 85, Role.HEALER, 260)).build());
				paint(panel, directory.resolve("collapsed.png"), 225, 520);
				for (Role role : Role.values()) named(panel, role.name() + ".options").setVisible(true);
				paint(panel, directory.resolve("expanded.png"), 225, 780);
				((CollapsibleSection) named(panel, "COLLECTOR.advanced")).setExpanded(true);
				paint(panel, directory.resolve("collector-advanced.png"), 225, 920);
				((CollapsibleSection) named(panel, "COLLECTOR.advanced")).setExpanded(false);
				panel.setOptions(new BaAutopilotConfig() {
					public boolean defenderMultiKill() { return true; }
					public boolean defenderOneTick() { return true; }
				});
				((CollapsibleSection) named(panel, "DEFENDER.advanced")).setExpanded(true);
				paint(panel, directory.resolve("defender-advanced.png"), 225, 1000);
			}
			catch (Exception e) { throw new RuntimeException(e); }
		});
	}

	private static void paint(BaAutopilotPanel panel, Path file, int width, int height) throws Exception
	{
		invalidate(panel);
		panel.setSize(new Dimension(width, height));
		layout(panel);
		layout(panel);
		BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
		Graphics2D graphics = image.createGraphics();
		panel.printAll(graphics);
		graphics.dispose();
		ImageIO.write(image, "png", file.toFile());
	}

	private static void invalidate(Container container)
	{
		for (Component child : container.getComponents()) if (child instanceof Container) invalidate((Container) child);
		container.invalidate();
	}

	private static void layout(Container container)
	{
		container.doLayout();
		for (Component child : container.getComponents()) if (child instanceof Container) layout((Container) child);
	}
}
