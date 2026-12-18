package com.bautopilot.baautopilot.state;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Per-wave record of penance healers: spawn order and the poisoned food that landed on each.
 * Spawn order is NPC-index order within a tick (indexes are handed out in spawn order).
 */
public class HealerLedger
{
	public static final class Entry
	{
		final int npcIndex;
		int order;
		int foods;
		int lastFoodTick = -1;
		int lastPoisonDamage = -1;
		int lastPoisonTick = -1;
		int spawnTick = -1;
		/** The tick (mod 5) its poison hits land on, -1 unknown; and the rhythm before the latest hit seen. */
		int phase = -1;
		int phaseBefore = -1;
		/** The last tick the poison now in it can still hit on. */
		int poisonUntil = -1;
		final Map<Integer, Integer> foodsByPeriod = new HashMap<>();

		Entry(int npcIndex)
		{
			this.npcIndex = npcIndex;
		}

		public int getOrder()
		{
			return order;
		}

		public int getFoods()
		{
			return foods;
		}

		public int getLastFoodTick()
		{
			return lastFoodTick;
		}

		public int getLastPoisonDamage()
		{
			return lastPoisonDamage;
		}

		public int getLastPoisonTick()
		{
			return lastPoisonTick;
		}

		/**
		 * The tick (mod 5) this healer's poison hits land on, or -1 while unknown. A healer ticks
		 * every 3 seconds; a food on an unpoisoned healer starts that rhythm (first hit 5 ticks
		 * later), a food on a poisoned one keeps it, and one poisoned within 3 seconds of spawning
		 * ticks on its spawn rhythm (BA Boosts heal guide; recorded: 3,733 of 5,400 gaps between
		 * hits are 5 ticks, the rest are a food's own hit).
		 */
		public int getPoisonPhase()
		{
			return phase;
		}

		public int foodsIn(int period)
		{
			return foodsByPeriod.getOrDefault(period, 0);
		}
	}

	private final Map<Integer, Entry> entries = new HashMap<>();
	private final List<Integer> pendingSpawns = new ArrayList<>();
	private int nextOrder = 1;

	public void reset()
	{
		entries.clear();
		pendingSpawns.clear();
		nextOrder = 1;
	}

	/** The index now belongs to a new NPC. */
	public void forget(int npcIndex)
	{
		entries.remove(npcIndex);
		pendingSpawns.remove(Integer.valueOf(npcIndex));
	}

	public void spawned(int npcIndex)
	{
		spawned(npcIndex, -1);
	}

	public void spawned(int npcIndex, int tick)
	{
		if (!entries.containsKey(npcIndex))
		{
			Entry e = new Entry(npcIndex);
			e.spawnTick = tick;
			entries.put(npcIndex, e);
			pendingSpawns.add(npcIndex);
		}
	}

	/** Assigns orders to this tick's spawns, lowest NPC index first. */
	public void endTick()
	{
		if (pendingSpawns.isEmpty())
		{
			return;
		}
		pendingSpawns.sort(Integer::compare);
		for (int idx : pendingSpawns)
		{
			entries.get(idx).order = nextOrder++;
		}
		pendingSpawns.clear();
	}

	/** Records one correct food on a healer. */
	public void fed(int npcIndex, int tick, int period)
	{
		Entry e = entries.get(npcIndex);
		if (e == null)
		{
			spawned(npcIndex);
			endTick();
			e = entries.get(npcIndex);
		}
		// A hit seen this same tick was this food's own 4, not a tick of the rhythm
		if (e.lastPoisonTick == tick)
		{
			e.phase = e.phaseBefore;
		}
		if (e.phase < 0 || tick > e.poisonUntil)
		{
			// Unpoisoned: the food starts the rhythm, unless it is still within the spawn's first interval
			e.phase = Math.floorMod(e.foods == 0 && e.spawnTick >= 0 && tick - e.spawnTick < 5 ? e.spawnTick : tick, 5);
		}
		// 20 hits from the next one
		e.poisonUntil = tick + 5 - Math.floorMod(tick - e.phase, 5) + 19 * 5;
		e.foods++;
		e.lastFoodTick = tick;
		e.foodsByPeriod.merge(period, 1, Integer::sum);
	}

	/** Poison damage is evidence of active poison, not evidence that another food landed. */
	public void poisonHit(int npcIndex, int amount, int tick)
	{
		Entry e = entries.get(npcIndex);
		if (e != null && amount > 0 && amount <= 4)
		{
			e.lastPoisonDamage = amount;
			e.lastPoisonTick = tick;
			// A hit that isn't your own food landing shows the rhythm directly
			if (tick != e.lastFoodTick)
			{
				e.phaseBefore = e.phase;
				e.phase = Math.floorMod(tick, 5);
			}
		}
	}

	public Entry get(int npcIndex)
	{
		return entries.get(npcIndex);
	}
}
