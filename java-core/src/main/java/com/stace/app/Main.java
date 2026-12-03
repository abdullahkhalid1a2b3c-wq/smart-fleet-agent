package com.stace.app;

import com.stace.adt.FleetDispatchGrid;
import com.stace.adt.VehicleState;
import com.stace.concurrency.ConcurrentDispatchEngine;
import com.stace.concurrency.DispatchTask;
import com.stace.dsl.FleetPolicyParserService;
import com.stace.dsl.PolicyParseResult;
import com.stace.dsl.PolicyRule;
import com.stace.model.DispatchLog;
import com.stace.model.FleetTelemetry;
import com.stace.model.PickupRequest;
import com.stace.routing.CityRoadGraph;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * End-to-end live simulation demo integrating:
 * <ul>
 *   <li>Phase 1: Immutable DTOs, {@link CityRoadGraph}, and {@link FleetDispatchGrid}</li>
 *   <li>Phase 2: ANTLR 4 {@link FleetPolicyParserService} and immutable {@link PolicyRule} AST</li>
 *   <li>Phase 3: Multi-threaded {@link ConcurrentDispatchEngine} and {@link MaptAiClient}</li>
 * </ul>
 */
public final class Main {

    public static void main(String[] args) throws InterruptedException {
        System.out.println("=== STACE Smart Fleet Agent: End-to-End Dispatch Simulation ===");

        // 1. Parse multi-rule FleetPolicy DSL script
        String policyScript = """
                WHEN battery < 20 THEN DISPATCH "CHARGE_STATION";
                WHEN priority >= 4 AND active_orders < 3 THEN DISPATCH "HIGH_PRIORITY";
                WHEN battery <= 25 OR active_orders == 0 THEN DISPATCH "IDLE_RETURN";
                """;
        FleetPolicyParserService parserService = new FleetPolicyParserService();
        PolicyParseResult parseResult = parserService.parse(policyScript);
        if (parseResult.hasErrors()) {
            System.err.println("DSL Parse Errors: " + parseResult.getSyntaxErrors());
            return;
        }
        List<PolicyRule> rules = parseResult.getRules();
        System.out.println("[DSL] Parsed " + rules.size() + " policy rules:");
        for (PolicyRule rule : rules) {
            System.out.println("  -> " + rule);
        }

        // 2. Initialize CityRoadGraph, FleetDispatchGrid, and autonomous vehicles
        CityRoadGraph roadGraph = new CityRoadGraph();
        roadGraph.addRoad("ZONE_ALPHA", "ZONE_BETA", 3.5, false);
        roadGraph.addRoad("ZONE_BETA", "ZONE_GAMMA", 2.8, false);
        roadGraph.addRoad("ZONE_GAMMA", "CHARGE_HUB", 1.9, false);
        roadGraph.addRoad("ZONE_ALPHA", "CHARGE_HUB", 4.2, false);

        FleetDispatchGrid grid = new FleetDispatchGrid(
                List.of("ZONE_ALPHA", "ZONE_BETA", "ZONE_GAMMA", "CHARGE_HUB"));
        grid.registerVehicle(new VehicleState("AV-101", "ZONE_ALPHA", 15.0, 3));
        grid.registerVehicle(new VehicleState("AV-102", "ZONE_BETA", 82.0, 3, List.of("ORD-001")));
        grid.registerVehicle(new VehicleState("AV-103", "ZONE_GAMMA", 64.0, 3));

        System.out.println("[GRID] Initialized zones: " + grid.getZones());
        System.out.println("[GRID] Registered vehicles: " + grid.getVehicles().size());

        // 3. Start ConcurrentDispatchEngine with 3 worker threads
        MaptAiClient aiClient = new MaptAiClient();
        List<DispatchTask> tasks = List.of(
                new DispatchTask(
                        new FleetTelemetry("AV-101", 31.5204, 74.3587, 15, List.of()),
                        new PickupRequest("REQ-901", 31.5204, 74.3587, 31.5400, 74.3700, 3, Instant.now())
                ),
                new DispatchTask(
                        new FleetTelemetry("AV-102", 31.5310, 74.3420, 82, List.of("ORD-001")),
                        new PickupRequest("REQ-902", 31.5310, 74.3420, 31.5600, 74.3800, 5, Instant.now())
                ),
                new DispatchTask(
                        new FleetTelemetry("AV-103", 31.5050, 74.3300, 64, List.of()),
                        new PickupRequest("REQ-903", 31.5050, 74.3300, 31.5150, 74.3550, 2, Instant.now())
                ),
                new DispatchTask(
                        new FleetTelemetry("AV-102", 31.5350, 74.3480, 78, List.of("ORD-001", "REQ-902")),
                        new PickupRequest("REQ-904", 31.5350, 74.3480, 31.5700, 74.3900, 4, Instant.now())
                )
        );

        System.out.println("\n[ENGINE] Starting ConcurrentDispatchEngine (3 worker threads, "
                + tasks.size() + " tasks)...");

        try (ConcurrentDispatchEngine engine = new ConcurrentDispatchEngine(
                3, grid, roadGraph, rules, aiClient)) {
            for (DispatchTask task : tasks) {
                engine.submitTask(task);
            }
            boolean finished = engine.awaitCompletion(15, TimeUnit.SECONDS);
            System.out.println("[ENGINE] All tasks completed=" + finished
                    + ", workerErrors=" + engine.getWorkerErrors().size());

            // 4. Print each DSL rule trigger, MAPT/Router decision, and final DispatchLog summary
            List<DispatchLog> logs = engine.getDispatchLogs();
            System.out.println("\n[DISPATCH LOG SUMMARY] Recorded " + logs.size() + " immutable DispatchLog entries:");
            for (DispatchLog log : logs) {
                System.out.printf(
                        "  [%s] vehicle=%s | request=%s | action=%s | dslRule=%s | zone=%s | source=%s | grid=%s | thread=%s%n",
                        log.getLogId(),
                        log.getVehicleId(),
                        log.getMetadata().get("requestId"),
                        log.getAction(),
                        log.getMetadata().get("dslRule"),
                        log.getMetadata().get("zone"),
                        log.getMetadata().get("source"),
                        log.getMetadata().get("gridStatus"),
                        log.getMetadata().get("workerThread")
                );
            }
        }

        System.out.println("=== Simulation Complete (ExecutorService shut down cleanly) ===");
    }
}
