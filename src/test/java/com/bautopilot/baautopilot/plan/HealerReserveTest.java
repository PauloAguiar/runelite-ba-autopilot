package com.bautopilot.baautopilot.plan;

import com.bautopilot.baautopilot.model.ArenaTiles;
import com.bautopilot.baautopilot.model.BaCall;
import com.bautopilot.baautopilot.model.BaIds;
import com.bautopilot.baautopilot.model.PenanceType;
import com.bautopilot.baautopilot.model.Role;
import com.bautopilot.baautopilot.state.PenanceView;
import com.bautopilot.baautopilot.state.Snapshot;
import com.bautopilot.baautopilot.state.TeammateView;
import java.util.List;
import java.util.Map;
import net.runelite.api.coords.WorldPoint;
import org.junit.Test;
import static org.junit.Assert.*;

public class HealerReserveTest
{
	private static final WorldPoint ME = ArenaTiles.p(ArenaTiles.REGION_WAVES_1_9, 50, 50);
	private static final Settings SETTINGS = Settings.builder().build();
	private final Planner planner = new Planner();

	private static PenanceView healer(int order, int hpBar)
	{
		return PenanceView.builder().npcIndex(order).order(order).type(PenanceType.HEALER).tile(ME.dy(1))
			.healthRatio(hpBar).healthScale(30).foods(1).lastFoodTick(995).build();
	}

	private static Snapshot base()
	{
		return Snapshot.builder().tick(1000).inArena(true).wave(5).waveTick(40).ticksToCallChange(10)
			.role(Role.HEALER).hp(77).maxHp(77).playerTile(ME).listenCall(BaCall.POISON_MEAT)
			.listenFresh(true).shoutDone(true).inventory(Map.of(BaCall.POISON_MEAT.getItemId(), 9))
			.penance(List.of(healer(1, 10), healer(2, 23), healer(3, 25), healer(4, 28))).build();
	}

	@Test
	public void finishTheLowestHpHealerRatherThanWaitAtFourPoison()
	{
		Instruction ins = planner.plan(base(), SETTINGS);
		assertEquals(Step.HEAL_FEED, ins.getStep());
		assertEquals("heal.reserve", ins.getTask());
		assertEquals(1, ins.getTarget().getId());
		assertTrue(ins.getHeadline().startsWith("Finish healer #1"));
		assertTrue(ins.getItems().contains(BaCall.POISON_MEAT.getItemId()));
		assertTrue(ins.getDetail().contains("1 reserve"));
	}

	@Test
	public void firstTagsAndWeakPoisonPreemptTheFinishTarget()
	{
		Instruction first = planner.plan(base(), SETTINGS);
		for (int fed : new int[]{-1, 960})
		{
			Snapshot next = base().toBuilder().tasks(first.getTasks()).lastTask(first.getTask()).lastTargetNpc(1)
				.penance(List.of(healer(1, 10), healer(2, 30).toBuilder().lastFoodTick(fed).build())).build();
			Instruction chosen = planner.plan(next, SETTINGS);
			assertEquals(2, chosen.getTarget().getId());
			assertEquals(fed < 0 ? "heal.cover" : "heal.feed", chosen.getTask());
		}
	}

	@Test
	public void savesFoodForFutureTagsAndCurrentHealersPoisonWillNotFinish()
	{
		// Wave 8, 12 ticks in with 38 left on the call: three more of the first five spawn before the
		// call changes (at 20, 30 and 40 ticks), and these two need a refresh before it does. Keep five.
		Snapshot early = base().toBuilder().wave(8).waveTick(12).ticksToCallChange(38)
			.penance(List.of(healer(1, 28), healer(2, 28))).build();
		assertEquals(5, HealerPlanner.foodToKeep(early, early.alive(PenanceType.HEALER)));
		// Four spare foods are enough for the poison to finish one of them (~64 HP against 50): a reserve comes out.
		assertEquals("heal.reserve", planner.plan(early.toBuilder().inventory(Map.of(BaCall.POISON_MEAT.getItemId(), 9)).build(), SETTINGS).getTask());
		assertNotEquals("heal.reserve", planner.plan(early.toBuilder().inventory(Map.of(BaCall.POISON_MEAT.getItemId(), 5)).build(), SETTINGS).getTask());
		// One spare food kills nothing sooner, so it is held...
		Instruction held = planner.plan(early.toBuilder().inventory(Map.of(BaCall.POISON_MEAT.getItemId(), 6)).build(), SETTINGS);
		assertEquals(Step.HEAL_SUPPORT, held.getStep());
		assertTrue(held.getDetail(), held.getDetail().contains("use it just before the call changes"));
		// ...and nothing more is due under this call once 10 ticks are left
		// (BA Boosts heal guide: use all of the called food).
		Snapshot late = early.toBuilder().waveTick(40).ticksToCallChange(10).build();
		assertEquals(0, HealerPlanner.foodToKeep(late, late.alive(PenanceType.HEALER)));
		// Spacing: the last food goes in as late as it can still land, keeping that poison at 4 into the next call.
		Snapshot last = late.toBuilder().waveTick(46).ticksToCallChange(4).inventory(Map.of(BaCall.POISON_MEAT.getItemId(), 1)).build();
		assertEquals("heal.space", planner.plan(last, SETTINGS).getTask());
		assertNotEquals(Step.HEAL_FEED, planner.plan(late.toBuilder().inventory(Map.of(BaCall.POISON_MEAT.getItemId(), 1)).build(), SETTINGS).getStep());
	}

	@Test
	public void stopsOnceTheRequiredKillOpensTheLastReserveSlot()
	{
		Snapshot next = base().toBuilder().healersKilled(1).penance(base().getPenance().subList(1, 4)).build();
		assertEquals(0, HealerPlanner.reservesWaiting(next));
		assertNotEquals(Step.HEAL_FEED, planner.plan(next, SETTINGS).getStep());
		// The reserve itself is always tagged when it appears.
		Instruction spawn = planner.plan(next.toBuilder().penance(List.of(healer(2, 20), healer(5, 30).toBuilder().lastFoodTick(-1).build())).build(), SETTINGS);
		assertEquals("heal.cover", spawn.getTask());
		assertEquals(5, spawn.getTarget().getId());
	}

	@Test
	public void multipleReservesNeedMultipleKillsAndDyingIsNotCountedTwice()
	{
		Snapshot s = base().toBuilder().wave(7).healersKilled(1).penance(List.of(
			healer(1, 0).toBuilder().dying(true).build(), healer(2, 10), healer(3, 20), healer(4, 25))).build();
		assertEquals(2, HealerPlanner.reservesWaiting(s));
		assertEquals("heal.reserve", planner.plan(s, SETTINGS).getTask());
		assertEquals(2, planner.plan(s, SETTINGS).getTarget().getId());
	}

	@Test
	public void observedReserveSpawnsAlsoProveTheirSlotsOpened()
	{
		Snapshot s = base().toBuilder().penance(List.of(healer(5, 20))).build();
		assertEquals(0, HealerPlanner.reservesWaiting(s));
		assertNotEquals("heal.reserve", planner.plan(s, SETTINGS).getTask());
		// Two reserves are already observed on wave 7, and another slot will open next hit.
		Snapshot missedKill = base().toBuilder().wave(7).healersKilled(1)
			.penance(List.of(healer(3, 20), healer(6, 2))).build();
		assertEquals(0, HealerPlanner.reservesWaiting(missedKill));
	}

	@Test
	public void noSpareFeedingForWavesWithoutReservesOrAnImminentPoisonKill()
	{
		for (int wave : new int[]{1, 2})
			assertNotEquals("heal.reserve", planner.plan(base().toBuilder().wave(wave).build(), SETTINGS).getTask());
		Snapshot dyingSoon = base().toBuilder().penance(List.of(healer(1, 2), healer(2, 25))).build();
		assertEquals(0, HealerPlanner.reservesWaiting(dyingSoon));
		assertNotEquals("heal.reserve", planner.plan(dyingSoon, SETTINGS).getTask());
	}

	@Test
	public void extraFeedingDoesNotChaseUnseenOrDistantHealersOrCrossTheCallChange()
	{
		PenanceView target = healer(1, 10);
		assertNotEquals("heal.reserve", planner.plan(base().toBuilder().penance(List.of())
			.unseenPenance(List.of(target.toBuilder().unseen(true).build())).build(), SETTINGS).getTask());
		assertNotEquals("heal.reserve", planner.plan(base().toBuilder().penance(List.of(target.toBuilder().tile(ME.dy(9)).build())).build(), SETTINGS).getTask());
		assertNotEquals("heal.reserve", planner.plan(base().toBuilder().ticksToCallChange(3).build(), SETTINGS).getTask());
		assertNotEquals("heal.reserve", planner.plan(base().toBuilder().listenFresh(false).build(), SETTINGS).getTask());
	}

	@Test
	public void smallHealthChangesKeepTheFinishTargetButALargeDifferenceReleasesIt()
	{
		Instruction first = planner.plan(base().toBuilder().penance(List.of(healer(1, 10), healer(2, 11))).build(), SETTINGS);
		Snapshot next = base().toBuilder().lastTask(first.getTask()).lastTargetNpc(1).tasks(first.getTasks())
			.penance(List.of(healer(1, 10), healer(2, 9))).build();
		assertEquals(1, planner.plan(next, SETTINGS).getTarget().getId());
		assertEquals(2, planner.plan(next.toBuilder().penance(List.of(healer(1, 20), healer(2, 7))).build(), SETTINGS).getTarget().getId());
	}

	@Test
	public void callsAndEmergencyHealingStillInterruptExtraFood()
	{
		assertEquals(Step.CALL, planner.plan(base().toBuilder().shoutCall(BaCall.BAIT_CRACKERS).shoutDone(false).build(), SETTINGS).getStep());
		Snapshot urgent = base().toBuilder().inventory(Map.of(BaCall.POISON_MEAT.getItemId(), 9, BaIds.VIAL_FULL, 1))
			.teammates(List.of(new TeammateView("Hurt", 10, 99))).build();
		assertEquals(Step.HEAL_TEAMMATE, planner.plan(urgent, SETTINGS).getStep());
	}

	@Test
	public void finishFocusSurvivesTheCallInterruptionAndClearsWhenItsSlotOpens()
	{
		Instruction started = planner.plan(base(), SETTINGS);
		Snapshot call = base().toBuilder().tasks(started.getTasks()).lastTask(started.getTask()).lastTargetNpc(1)
			.listenFresh(false).build();
		Instruction interrupted = planner.plan(call, SETTINGS);
		assertEquals(TaskMemory.Status.BLOCKED, interrupted.getTasks().getEntries().get("heal.reserve").getStatus());
		Snapshot resumed = base().toBuilder().tasks(interrupted.getTasks()).lastTask("call").lastTargetNpc(-1)
			.penance(List.of(healer(1, 10), healer(2, 9))).build();
		assertEquals(1, planner.plan(resumed, SETTINGS).getTarget().getId());
		Instruction complete = planner.plan(resumed.toBuilder().healersKilled(1).build(), SETTINGS);
		assertFalse(complete.getTasks().getEntries().containsKey("heal.reserve"));
	}

	/** Wave 5 has five healers: #3-#5 alive and two killed, so none is still to spawn. */
	private static Snapshot healersLast()
	{
		return base().toBuilder().healersKilled(2)
			.penance(List.of(healer(3, 20), healer(4, 12), healer(5, 28))).build();
	}

	/** The healers are done with the last one: the food goes on the healthiest, the poison finishes the rest. */
	@Test
	public void allHealersOutSpendsTheRestOfTheFoodOnTheHealthiest()
	{
		Instruction ins = planner.plan(healersLast(), SETTINGS);
		assertEquals(Step.HEAL_FEED, ins.getStep());
		assertEquals("heal.finish", ins.getTask());
		assertEquals(5, ins.getTarget().getId());
		assertTrue(ins.getHeadline().startsWith("Finish healer #5"));
		assertTrue(ins.getDetail().contains("the healer that would die last"));
		// Other penance still alive doesn't change it.
		Snapshot fighting = healersLast().toBuilder().penance(List.of(healer(3, 20), healer(4, 12), healer(5, 28),
			PenanceView.builder().npcIndex(20).type(PenanceType.RUNNER).tile(ME.dx(3)).build())).build();
		assertEquals("heal.finish", planner.plan(fighting, SETTINGS).getTask());
		// Once it's no healthier than the next by a food's worth, it stays the target (no back and forth).
		Snapshot next = healersLast().toBuilder().tasks(ins.getTasks()).lastTask(ins.getTask()).lastTargetNpc(5)
			.penance(List.of(healer(3, 20), healer(4, 12), healer(5, 19))).build();
		assertEquals(5, planner.plan(next, SETTINGS).getTarget().getId());
		// Clearly below another one: switch.
		Snapshot lower = next.toBuilder().penance(List.of(healer(3, 20), healer(4, 12), healer(5, 10))).build();
		assertEquals(3, planner.plan(lower, SETTINGS).getTarget().getId());
	}

	@Test
	public void noFinishingWhileHealersAreStillToCome()
	{
		// A healer still to spawn: the food is kept for its first tag.
		Snapshot toCome = healersLast().toBuilder().healersKilled(1).build();
		assertNotEquals("heal.finish", planner.plan(toCome, SETTINGS).getTask());
		// A teammate under the heal threshold (but not in danger) is healed first.
		Snapshot hurt = healersLast().toBuilder().inventory(Map.of(BaCall.POISON_MEAT.getItemId(), 9, BaIds.VIAL_FULL, 1))
			.teammates(List.of(new TeammateView("Hurt", 40, 99))).build();
		assertEquals(Step.HEAL_TEAMMATE, planner.plan(hurt, SETTINGS).getStep());
		// No called food left: nothing to spend.
		Snapshot empty = healersLast().toBuilder().inventory(Map.of()).build();
		assertNotEquals("heal.finish", planner.plan(empty, SETTINGS).getTask());
	}

	@Test
	public void finishingTheLastHealersYieldsToAFirstTagOrWeakPoison()
	{
		Snapshot weak = healersLast().toBuilder().penance(List.of(healer(3, 20), healer(4, 12),
			healer(5, 28).toBuilder().lastFoodTick(960).build())).build();
		Instruction ins = planner.plan(weak, SETTINGS);
		assertEquals("heal.feed", ins.getTask());
		assertEquals(5, ins.getTarget().getId());
	}

	/** A healer the poison won't finish needs a refresh later in the call: its food isn't spent on finishing. */
	@Test
	public void finishingKeepsOneFoodForEachOtherHealerThatWillNeedARefresh()
	{
		// #4 and #5 were fed 20 ticks ago: still at 4 a hit, but 30 poison damage left against ~45 HP.
		List<PenanceView> healers = List.of(healer(3, 12), healer(4, 27).toBuilder().lastFoodTick(980).build(),
			healer(5, 29).toBuilder().lastFoodTick(980).build());
		Snapshot s = healersLast().toBuilder().penance(healers).build();
		assertEquals(4, healers.get(1).nextPoisonHit(1000));
		Instruction two = planner.plan(s.toBuilder().inventory(Map.of(BaCall.POISON_MEAT.getItemId(), 2)).build(), SETTINGS);
		assertEquals("heal.finish", two.getTask());
		assertEquals(5, two.getTarget().getId());
		assertTrue(two.getDetail().contains("Keep 1 for the healer"));
		// The last food is #4's refresh.
		Instruction one = planner.plan(s.toBuilder().inventory(Map.of(BaCall.POISON_MEAT.getItemId(), 1)).build(), SETTINGS);
		assertNotEquals(Step.HEAL_FEED, one.getStep());
	}

	/** Out of the called food with the call about to change: Stock-Up (all three foods), not a trip for this call. */
	@Test
	public void aFoodTripThatOverlapsTheCallChangeBecomesAStockUp()
	{
		// Past the first call, where an empty inventory is always a Stock-Up.
		Snapshot.SnapshotBuilder b = base().toBuilder().inventory(Map.of()).waveTick(100)
			.objects(List.of(new com.bautopilot.baautopilot.state.ObjectView(BaIds.HEALER_MACHINE, ME.dx(12))));
		// 7 ticks to the machine + 2 margin = 9.
		Instruction inTime = planner.plan(b.ticksToCallChange(10).build(), SETTINGS);
		assertEquals(Step.HEAL_TAKE_FOOD, inTime.getStep());
		assertTrue(inTime.getHeadline(), inTime.getHeadline().startsWith("Take "));
		Instruction late = planner.plan(b.ticksToCallChange(9).build(), SETTINGS);
		assertEquals(Step.HEAL_TAKE_FOOD, late.getStep());
		assertEquals("Stock-Up at the healer item machine", late.getHeadline());
		assertTrue(late.getDetail(), late.getDetail().contains("The call changes in 9 ticks"));
	}

	/**
	 * A weakening poison about to kill the healer isn't refreshed; one it won't kill is, and so is
	 * one that would take much longer to die without the food.
	 */
	@Test
	public void aHealerItsPoisonKillsAboutAsSoonIsNotRefreshed()
	{
		// Fed 30 ticks ago: 3 a hit now. Health bar 1/30: 1 HP at most, dead on the next hit.
		PenanceView dying = healer(1, 1).toBuilder().lastFoodTick(970).build();
		PenanceView surviving = healer(2, 28).toBuilder().lastFoodTick(970).build();
		assertEquals(3, dying.nextPoisonHit(1000));
		// Healers still to come, so no finishing step: wave 5, two out, none killed.
		Snapshot s = base().toBuilder().penance(List.of(dying)).build();
		Instruction leave = planner.plan(s, SETTINGS);
		assertTrue(leave.getHeadline(), !"heal.feed".equals(leave.getTask()));
		Instruction refresh = planner.plan(s.toBuilder().penance(List.of(dying, surviving)).build(), SETTINGS);
		assertEquals("heal.feed", refresh.getTask());
		assertEquals(2, refresh.getTarget().getId());
		// ~8 HP on a poison down to 2 a hit: it would take four more hits. A food kills it in one.
		PenanceView slow = healer(1, 5).toBuilder().lastFoodTick(945).build();
		assertEquals(2, slow.nextPoisonHit(1000));
		Instruction quicker = planner.plan(s.toBuilder().penance(List.of(slow)).build(), SETTINGS);
		assertEquals("heal.feed", quicker.getTask());
		assertEquals(1, quicker.getTarget().getId());
	}

	/** Finishing goes to the healer that would die last, which can be a low one on weak poison. */
	@Test
	public void finishingTargetsTheLatestPredictedDeath()
	{
		// #3: 12 HP on fresh poison, dead in 3 hits. #4: ~9 HP on a poison down to 1 a hit: 5 damage left, never.
		PenanceView fresh = healer(3, 6);
		PenanceView fading = healer(4, 4).toBuilder().lastFoodTick(920).build();
		assertEquals(Integer.MAX_VALUE, fading.ticksToPoisonDeath(9, 1000));
		assertEquals(15, fresh.ticksToPoisonDeath(12, 1000));
		Snapshot s = healersLast().toBuilder().penance(List.of(fresh, healer(5, 6), fading.toBuilder().lastFoodTick(995).build())).build();
		assertEquals("heal.finish", planner.plan(s, SETTINGS).getTask());
	}

	/** Food only goes on a reserve kill when it frees the slot on an earlier 6-second spawn mark. */
	@Test
	public void reserveFoodMustBringASpawnMarkForward()
	{
		// ~3 HP on fresh poison (rhythm known): the next poison hit kills it anyway. A healthier one is worth the food.
		PenanceView dying = healer(1, 2).toBuilder().poisonPhase(0).build();
		PenanceView healthy = healer(2, 14).toBuilder().poisonPhase(0).build();
		// Wave 7 has three reserves: the dying one frees a slot by itself, the food goes where it frees another.
		Snapshot s = base().toBuilder().wave(7).waveTick(12).ticksToCallChange(38).penance(List.of(dying, healthy)).build();
		Instruction ins = planner.plan(s, SETTINGS);
		assertEquals("heal.reserve", ins.getTask());
		assertEquals(2, ins.getTarget().getId());
		// A poison death on a spawn mark counts for it; a food's kill on the mark waits for the next one.
		assertEquals(1010, HealerPlanner.spawnMark(base().toBuilder().waveTick(40).build(), 1010 * 2));
		assertEquals(1020, HealerPlanner.spawnMark(base().toBuilder().waveTick(40).build(), 1010 * 2 + 1));
	}

	/** Guessing food is opt-in: right after a call change, tag a new healer with the two foods the call can be. */
	@Test
	public void guessingTheFoodOnANewCallIsOptIn()
	{
		// The old call was meat and no new call has come; a fresh healer is beside you.
		PenanceView fresh = healer(3, 30).toBuilder().foods(0).lastFoodTick(-1).build();
		Snapshot s = base().toBuilder().listenFresh(false).waveTick(102).ticksToCallChange(48)
			.inventory(Map.of(BaCall.POISON_MEAT.getItemId(), 3, BaCall.POISON_TOFU.getItemId(), 9, BaCall.POISON_WORMS.getItemId(), 9))
			.penance(List.of(healer(1, 10), fresh)).build();
		Instruction wait = planner.plan(s, SETTINGS);
		assertEquals(Step.HEAL_WAIT_CALL, wait.getStep());
		Instruction guess = planner.plan(s, SETTINGS.toBuilder().healerGuessFood(true).build());
		assertEquals(Step.HEAL_FEED, guess.getStep());
		assertEquals("Guess the food on healer #3", guess.getHeadline());
		assertEquals(3, guess.getTarget().getId());
		assertTrue(guess.getItems().contains(BaCall.POISON_TOFU.getItemId()));
		assertTrue(guess.getItems().contains(BaCall.POISON_WORMS.getItemId()));
		// Never the old call's food.
		assertFalse(guess.getItems().contains(BaCall.POISON_MEAT.getItemId()));
		// Nobody unpoisoned in view: wait for the call as usual.
		Instruction none = planner.plan(s.toBuilder().penance(List.of(healer(1, 10))).build(), SETTINGS.toBuilder().healerGuessFood(true).build());
		assertEquals(Step.HEAL_WAIT_CALL, none.getStep());
	}

	@Test
	public void waitingForTheNextHealerCountsDownToItsSpawn()
	{
		Snapshot.SnapshotBuilder b = base().toBuilder().penance(List.of()).healersKilled(1);
		assertEquals("Wait: next healer in 6s", new Planner().plan(b.waveTick(40).build(), Settings.builder().build()).getHeadline());
		assertEquals("Wait: next healer in 1s", new Planner().plan(b.waveTick(48).build(), Settings.builder().build()).getHeadline());
		assertEquals("Wait: next healer now", new Planner().plan(b.waveTick(49).build(), Settings.builder().build()).getHeadline());
	}
}
