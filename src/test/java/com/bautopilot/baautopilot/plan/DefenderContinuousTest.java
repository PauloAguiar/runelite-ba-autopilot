package com.bautopilot.baautopilot.plan;

import com.bautopilot.baautopilot.BaAutopilotConfig;
import com.bautopilot.baautopilot.model.*;
import com.bautopilot.baautopilot.state.*;
import java.util.List;
import java.util.Map;
import net.runelite.api.coords.WorldPoint;
import org.junit.Test;
import static org.junit.Assert.*;

public class DefenderContinuousTest
{
	private final Settings settings = Settings.builder().safetyBait(false).build();
	private final Planner planner = new Planner();
	private static final WorldPoint FOOD = ArenaTiles.trapFood(5);
	private static Snapshot base()
	{
		return Snapshot.builder().inArena(true).tick(1000).role(Role.DEFENDER).wave(5).waveTick(100)
			.callPeriod(2).ticksToCallChange(45).shoutDone(true).listenCall(BaCall.BAIT_WORMS).listenFresh(true)
			.playerTile(FOOD).hp(77).maxHp(77).freeSlots(8).trapCharges(2).hasHammer(true).logsTaken(4)
			.inventory(Map.of(BaIds.LOGS, 2, BaCall.BAIT_WORMS.getItemId(), 8,
				BaCall.BAIT_TOFU.getItemId(), 8, BaCall.BAIT_CRACKERS.getItemId(), 8))
			.groundItems(List.of(new GroundItemView(BaCall.BAIT_WORMS.getItemId(), FOOD, 4, true, 990),
				new GroundItemView(BaCall.BAIT_WORMS.getItemId(), ArenaTiles.mainstack(5), 4, true, 990),
				new GroundItemView(BaCall.BAIT_TOFU.getItemId(), ArenaTiles.defenderPattern(5).get(2).getTile(), 1, false, 990)))
			.objects(List.of(new ObjectView(BaIds.TRAP_FULL, FOOD.dy(-1))))
			.penance(List.of(PenanceView.builder().npcIndex(1).type(PenanceType.RUNNER).tile(FOOD.dx(1)).build(),
				PenanceView.builder().npcIndex(2).type(PenanceType.RUNNER).tile(FOOD.dy(1)).build())).build();
	}
	private Instruction plan(Snapshot s) { return planner.plan(s, settings); }

	@Test public void continuousUpkeepIsTheDefaultAndMultikillsAreExplicitlyOptIn()
	{
		assertFalse(new BaAutopilotConfig() { }.defenderMultiKill());
		assertFalse(Settings.builder().build().isDefenderMultiKill());
		Instruction aside = plan(base());
		assertEquals(Step.DEF_SERVICE, aside.getStep());
		assertEquals(ArenaTiles.defenderService(5), aside.getTarget().getTile());
		Instruction advanced = planner.plan(base(), settings.toBuilder().defenderMultiKill(true).build());
		assertEquals(Step.DEF_STEP, advanced.getStep());
		assertEquals("def.step", advanced.getTask());
	}

	@Test public void brokenTrapWalksToTheRepairSpotThenFixesBeforeAnyBaitOrStickyReserve()
	{
		for (int wave : new int[]{5, 10})
		{
			WorldPoint food = ArenaTiles.trapFood(wave);
			Snapshot broken = base().toBuilder().wave(wave).trapCharges(0).playerTile(food.dx(-3))
				.lastTask("def.trapfood").groundItems(List.of()).objects(List.of(new ObjectView(BaIds.TRAP_BROKEN, food.dy(-1)))).build();
			Instruction walk = plan(broken);
			assertEquals(Step.DEF_REPAIR_POSITION, walk.getStep());
			assertEquals(food, walk.getTarget().getTile());
			assertEquals("def.repair", walk.getTask());
			assertEquals("REPAIR SPOT", walk.getStep().getTag());
			Instruction fix = plan(broken.toBuilder().playerTile(food).lastTask(walk.getTask()).build());
			assertEquals(Step.DEF_REPAIR, fix.getStep());
			assertTrue(fix.getDetail().contains("Stay on the food tile"));
		}
	}

	@Test public void repairFoodAndStepAsideHaveClearCompletionConditions()
	{
		Snapshot onFood = base().toBuilder().trapCharges(0).groundItems(List.of()).build();
		assertEquals(Step.DEF_REPAIR, plan(onFood).getStep());
		Snapshot repaired = onFood.toBuilder().trapCharges(2).lastTask("def.repair").build();
		Instruction drop = plan(repaired);
		assertEquals(Step.DEF_DROP, drop.getStep());
		assertEquals(FOOD, drop.getTarget().getTile());
		Snapshot stocked = repaired.toBuilder().groundItems(base().getGroundItems()).lastTask(drop.getTask()).build();
		assertEquals(Step.DEF_SERVICE, plan(stocked).getStep());
		Instruction watch = plan(stocked.toBuilder().playerTile(ArenaTiles.defenderService(5)).lastTask("def.clear").build());
		assertEquals(Step.DEF_WATCH, watch.getStep());
		assertEquals(Target.NONE, watch.getTarget());
	}

	@Test public void routineUncalledBaitReservesCannotPullThePlayerAwayAfterSteppingAside()
	{
		Snapshot enough = base().toBuilder().playerTile(ArenaTiles.defenderService(5)).lastTask("def.reserve")
			.inventory(Map.of(BaIds.LOGS, 2, BaCall.BAIT_WORMS.getItemId(), 8, BaCall.BAIT_TOFU.getItemId(), 1,
				BaCall.BAIT_CRACKERS.getItemId(), 8)).build();
		assertEquals(Step.DEF_WATCH, plan(enough).getStep());
		assertNotEquals("def.reserve", plan(enough).getTask());
	}

	@Test public void staleCallsNeverDropNewFoodAndOneChargeDoesNotRequestAMultikill()
	{
		Snapshot waiting = base().toBuilder().trapCharges(1).listenFresh(false).groundItems(List.of()).build();
		Instruction result = plan(waiting);
		assertEquals(Step.DEF_WAIT_CALL, result.getStep());
		assertEquals(FOOD, result.getTarget().getTile());
		assertNotEquals(Step.DEF_DROP, result.getStep());
		assertNotEquals(Step.DEF_HOLD, result.getStep());
		assertNotEquals(Step.DEF_STEP, result.getStep());
		assertFalse(result.getDetail().contains("multi-kill"));
	}

	@Test public void repairToolsAreRequestedBeforeTheRepairPosition()
	{
		Snapshot missing = base().toBuilder().trapCharges(0).hasHammer(false)
			.groundItems(List.of(new GroundItemView(BaIds.HAMMER, FOOD.dx(-5), 1, false, 990))).build();
		assertEquals(Step.DEF_HAMMER, plan(missing).getStep());
		assertTrue(plan(missing).getDetail().contains("repair"));
		assertEquals(Step.DEF_HAMMER, plan(missing.toBuilder().groundItems(List.of()).build()).getStep());
	}

	/** 1-tick timer: STEP shows on call tick 9 of every 10, counted down in ticks, and one charge is enough. */
	@Test public void oneTickTimerCountsDownToTheMultiKillTickAndReleasesOnOneCharge()
	{
		Settings oneTick = settings.toBuilder().defenderMultiKill(true).defenderOneTick(true).build();
		// 5 ticks into the call: 4 more to call tick 9.
		Instruction counting = planner.plan(base(), oneTick);
		assertEquals(Step.DEF_HOLD, counting.getStep());
		assertEquals("def.step", counting.getTask());
		assertEquals("Step off at 25s", counting.getHeadline());
		assertEquals(FOOD, counting.getTarget().getTile());
		assertEquals("Step in 4", counting.getTarget().getLabel());
		assertEquals(4, counting.getCountdown());
		Instruction last = planner.plan(base().toBuilder().ticksToCallChange(42).build(), oneTick);
		assertEquals(1, last.getCountdown());
		// Call tick 9: click now.
		Snapshot onTick = base().toBuilder().ticksToCallChange(41).build();
		Instruction step = planner.plan(onTick, oneTick);
		assertEquals(Step.DEF_STEP, step.getStep());
		assertEquals("Step off now", step.getHeadline());
		assertEquals(0, step.getCountdown());
		// The slow method counts down the same way, to its own tick: 5 ticks into the call it steps now.
		Settings slowMethod = settings.toBuilder().defenderMultiKill(true).build();
		assertEquals(0, planner.plan(base(), slowMethod).getCountdown());
		assertEquals(1, planner.plan(base().toBuilder().ticksToCallChange(49).build(), slowMethod).getCountdown());
		assertEquals(ArenaTiles.trapStep(5), step.getTarget().getTile());
		// One charge is enough for the 1-tick method; the slow method fixes the trap first.
		Snapshot worn = onTick.toBuilder().trapCharges(1).build();
		assertEquals(Step.DEF_STEP, planner.plan(worn, oneTick).getStep());
		assertNotEquals(Step.DEF_STEP, planner.plan(worn, settings.toBuilder().defenderMultiKill(true).build()).getStep());
	}

	/** A missed STEP doesn't turn into a late (slow) release: the count restarts for the next multi-kill tick. */
	@Test public void aMissedOneTickStepWaitsForTheNextMultiKillTick()
	{
		Settings oneTick = settings.toBuilder().defenderMultiKill(true).defenderOneTick(true).build();
		Instruction step = planner.plan(base().toBuilder().ticksToCallChange(41).build(), oneTick);
		assertEquals(Step.DEF_STEP, step.getStep());
		Snapshot stillOnFood = base().toBuilder().tick(1001).ticksToCallChange(40).tasks(step.getTasks())
			.lastTask(step.getTask()).lastStep(step.getStep()).lastActionTarget(step.getTarget()).build();
		Instruction again = planner.plan(stillOnFood, oneTick);
		assertEquals(Step.DEF_HOLD, again.getStep());
		assertEquals(9, again.getCountdown());
	}

	/** A bait trip that can't be taken and dropped before the call changes becomes a Stock-Up (all three baits). */
	@Test public void aBaitTripThatOverlapsTheCallChangeBecomesAStockUp()
	{
		// No Worms left, nothing on the trap: the machine is 10 tiles away, the trap food 10 back.
		Snapshot.SnapshotBuilder b = base().toBuilder()
			.inventory(Map.of(BaIds.LOGS, 2, BaCall.BAIT_TOFU.getItemId(), 8))
			.groundItems(List.of())
			.objects(List.of(new ObjectView(BaIds.TRAP_FULL, FOOD.dy(-1)), new ObjectView(BaIds.DEFENDER_MACHINE, FOOD.dx(10))));
		// 6 ticks there (click + 10 tiles running) + 5 back + 2 margin = 13.
		Instruction inTime = plan(b.ticksToCallChange(20).build());
		assertEquals(Step.DEF_TAKE_BAIT, inTime.getStep());
		assertTrue(inTime.getHeadline(), inTime.getHeadline().startsWith("Take 4 Worms"));
		Instruction late = plan(b.ticksToCallChange(8).build());
		assertEquals(Step.DEF_TAKE_BAIT, late.getStep());
		assertEquals("Stock-Up at the defender item machine", late.getHeadline());
		assertTrue(late.getDetail(), late.getDetail().contains("The call changes in 8 ticks"));
		// An unknown call timer never blocks the trip.
		assertTrue(plan(b.ticksToCallChange(-1).build()).getHeadline().startsWith("Take 4 Worms"));
	}

	/** Optimize logs: one repair per stack the trap can't release as it stands, not one per two runners. */
	@Test public void optimizeLogsCountsARepairPerStackForEitherMethod()
	{
		Settings slow = settings.toBuilder().defenderMultiKill(true).build();
		Settings oneTick = slow.toBuilder().defenderOneTick(true).build();
		// Wave 9: nine runners, five out first, so two stacks. Without the option: 4 logs.
		Snapshot w9 = base().toBuilder().wave(9).build();
		assertEquals(4, DefenderPlanner.logsNeeded(w9, 9, slow));
		assertEquals(4, DefenderPlanner.logsNeeded(w9, 9, oneTick));
		Settings slowLogs = slow.toBuilder().defenderOptimizeLogs(true).build();
		Settings oneTickLogs = oneTick.toBuilder().defenderOptimizeLogs(true).build();
		// A full trap covers the first stack either way: one repair for the second.
		assertEquals(1, DefenderPlanner.logsNeeded(w9, 9, slowLogs));
		assertEquals(1, DefenderPlanner.logsNeeded(w9, 9, oneTickLogs));
		// One charge releases a 1-tick stack but not a slow one, which needs a repair first.
		Snapshot worn = w9.toBuilder().trapCharges(1).build();
		assertEquals(2, DefenderPlanner.logsNeeded(worn, 9, slowLogs));
		assertEquals(1, DefenderPlanner.logsNeeded(worn, 9, oneTickLogs));
		// The first stack is dead and the trap is broken: the four left are one more stack, one log.
		Snapshot second = w9.toBuilder().runnersKilled(5).trapCharges(0).build();
		assertEquals(1, DefenderPlanner.logsNeeded(second, 9, slowLogs));
		assertEquals(1, DefenderPlanner.logsNeeded(second, 9, oneTickLogs));
		// Wave 1: both runners are one stack, no repair.
		assertEquals(0, DefenderPlanner.logsNeeded(base().toBuilder().wave(1).build(), 1, oneTickLogs));
		// Only with multikills on.
		assertEquals(4, DefenderPlanner.logsNeeded(w9, 9, settings.toBuilder().defenderOptimizeLogs(true).build()));
	}

	/** 1-tick releases the whole stack at once: no count while a runner is still on its way, and no lone release. */
	@Test public void oneTickWaitsForEveryRunnerOnItsWay()
	{
		Settings oneTick = settings.toBuilder().defenderMultiKill(true).defenderOneTick(true).build();
		PenanceView coming = PenanceView.builder().npcIndex(3).type(PenanceType.RUNNER).tile(FOOD.dy(6)).build();
		List<PenanceView> withThird = List.of(base().getPenance().get(0), base().getPenance().get(1), coming);
		Instruction waiting = planner.plan(base().toBuilder().penance(withThird).build(), oneTick);
		assertEquals(Step.DEF_HOLD, waiting.getStep());
		assertEquals("Hold on the trap food", waiting.getHeadline());
		assertEquals(-1, waiting.getCountdown());
		assertTrue(waiting.getDetail(), waiting.getDetail().contains("still on the way"));
		// One runner beside the food and another coming: it waits, where the slow method may let it eat.
		Instruction lone = planner.plan(base().toBuilder().penance(List.of(base().getPenance().get(0), coming)).build(), oneTick);
		assertNotEquals(Step.DEF_STEP, lone.getStep());
		// All three beside the food: the count runs.
		List<PenanceView> ready = List.of(base().getPenance().get(0), base().getPenance().get(1), coming.toBuilder().tile(FOOD.dx(-1)).build());
		assertTrue(planner.plan(base().toBuilder().penance(ready).build(), oneTick).getCountdown() >= 0);
	}

	/** Waves 1-9: the trap is on the tile south of the food, so the step goes one past it; wave 10's trap is east. */
	@Test public void theStepTileIsNeverTheTrapItself()
	{
		assertEquals(ArenaTiles.trapFood(5).dy(-2), ArenaTiles.trapStep(5));
		assertEquals(ArenaTiles.trapFood(10).dy(-1), ArenaTiles.trapStep(10));
	}
}
