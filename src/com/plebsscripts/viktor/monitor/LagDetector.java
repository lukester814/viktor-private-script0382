package com.plebsscripts.viktor.monitor;

import com.plebsscripts.viktor.util.Logs;
import org.dreambot.api.methods.Calculations;

import java.util.LinkedList;
import java.util.Queue;

/**
 * Detects and monitors client-side lag spikes by tracking game tick delays,
 * action response times, and overall client responsiveness.
 *
 * OSRS runs on 600ms game ticks - significant deviations indicate lag.
 */
public class LagDetector {

    // Expected game tick duration in milliseconds
    private static final long EXPECTED_TICK_MS = 600;

    // Lag thresholds
    private static final long MINOR_LAG_THRESHOLD_MS = 1000;  // 1 second
    private static final long MAJOR_LAG_THRESHOLD_MS = 2000;  // 2 seconds
    private static final long SEVERE_LAG_THRESHOLD_MS = 5000; // 5 seconds

    // Tracking windows
    private static final int TICK_HISTORY_SIZE = 50; // Track last 50 ticks
    private static final int ACTION_HISTORY_SIZE = 20; // Track last 20 actions

    // Tick timing
    private long lastTickTime = 0;
    private Queue<Long> tickDelays = new LinkedList<>();
    private double averageTickDelay = EXPECTED_TICK_MS;

    // Action timing
    private Queue<Long> actionDelays = new LinkedList<>();
    private double averageActionDelay = 0;

    // Lag spike counters
    private int minorLagSpikes = 0;
    private int majorLagSpikes = 0;
    private int severeLagSpikes = 0;
    private long lastSevereLagTime = 0;

    // State tracking
    private boolean isLagging = false;
    private long lagStartTime = 0;
    private long totalLagTimeMs = 0;

    // Action timing helpers
    private long lastActionStartTime = 0;

    /**
     * Call this on every game tick to track tick timing
     */
    public void recordTick() {
        long currentTime = System.currentTimeMillis();

        if (lastTickTime > 0) {
            long tickDelay = currentTime - lastTickTime;

            // Add to history
            tickDelays.add(tickDelay);
            if (tickDelays.size() > TICK_HISTORY_SIZE) {
                tickDelays.poll();
            }

            // Update average
            averageTickDelay = tickDelays.stream()
                .mapToLong(Long::longValue)
                .average()
                .orElse(EXPECTED_TICK_MS);

            // Check for lag spikes
            if (tickDelay >= SEVERE_LAG_THRESHOLD_MS) {
                severeLagSpikes++;
                lastSevereLagTime = currentTime;
                Logs.warn(String.format("⚠ SEVERE LAG DETECTED: %dms tick delay (expected %dms)",
                    tickDelay, EXPECTED_TICK_MS));

                if (!isLagging) {
                    isLagging = true;
                    lagStartTime = currentTime;
                }
            } else if (tickDelay >= MAJOR_LAG_THRESHOLD_MS) {
                majorLagSpikes++;
                Logs.warn(String.format("⚠ Major lag detected: %dms tick delay", tickDelay));

                if (!isLagging) {
                    isLagging = true;
                    lagStartTime = currentTime;
                }
            } else if (tickDelay >= MINOR_LAG_THRESHOLD_MS) {
                minorLagSpikes++;
                if (Calculations.random(1, 5) == 1) { // Log 20% of minor lags to avoid spam
                    Logs.debug(String.format("Minor lag: %dms tick delay", tickDelay));
                }
            } else {
                // No significant lag
                if (isLagging) {
                    long lagDuration = currentTime - lagStartTime;
                    totalLagTimeMs += lagDuration;
                    Logs.info(String.format("✓ Lag resolved after %dms", lagDuration));
                    isLagging = false;
                }
            }
        }

        lastTickTime = currentTime;
    }

    /**
     * Call this when starting an action (e.g., clicking GE, opening bank)
     */
    public void startAction() {
        lastActionStartTime = System.currentTimeMillis();
    }

    /**
     * Call this when action completes (e.g., interface opens, widget appears)
     */
    public void endAction() {
        if (lastActionStartTime > 0) {
            long actionDelay = System.currentTimeMillis() - lastActionStartTime;

            actionDelays.add(actionDelay);
            if (actionDelays.size() > ACTION_HISTORY_SIZE) {
                actionDelays.poll();
            }

            averageActionDelay = actionDelays.stream()
                .mapToLong(Long::longValue)
                .average()
                .orElse(0);

            // Log slow actions
            if (actionDelay > 3000) {
                Logs.warn(String.format("⚠ Slow action response: %dms", actionDelay));
            }

            lastActionStartTime = 0;
        }
    }

    /**
     * Returns true if currently experiencing severe lag
     */
    public boolean isSevereLag() {
        return isLagging && (System.currentTimeMillis() - lagStartTime) < 10000;
    }

    /**
     * Returns true if lag detected in the last N seconds
     */
    public boolean hasRecentLag(int seconds) {
        return (System.currentTimeMillis() - lastSevereLagTime) < (seconds * 1000L);
    }

    /**
     * Get average tick delay in ms
     */
    public double getAverageTickDelay() {
        return averageTickDelay;
    }

    /**
     * Get average action response time in ms
     */
    public double getAverageActionDelay() {
        return averageActionDelay;
    }

    /**
     * Get lag health percentage (100 = no lag, 0 = constant severe lag)
     */
    public int getLagHealthPercent() {
        if (averageTickDelay <= EXPECTED_TICK_MS) {
            return 100;
        }

        // Calculate based on deviation from expected tick time
        double deviationPercent = ((averageTickDelay - EXPECTED_TICK_MS) / EXPECTED_TICK_MS) * 100;
        int health = (int) Math.max(0, 100 - deviationPercent);

        return health;
    }

    /**
     * Get total lag spike count
     */
    public int getTotalLagSpikes() {
        return minorLagSpikes + majorLagSpikes + severeLagSpikes;
    }

    /**
     * Get detailed lag statistics
     */
    public String getDetailedStats() {
        return String.format(
            "Lag Stats: Avg Tick: %.0fms | Avg Action: %.0fms | Spikes: %d minor, %d major, %d severe | Health: %d%%",
            averageTickDelay,
            averageActionDelay,
            minorLagSpikes,
            majorLagSpikes,
            severeLagSpikes,
            getLagHealthPercent()
        );
    }

    /**
     * Get compact lag status for overlay
     */
    public String getCompactStatus() {
        if (isSevereLag()) {
            return "⚠ LAGGING";
        } else if (hasRecentLag(30)) {
            return "⚠ Recent Lag";
        } else if (getLagHealthPercent() < 80) {
            return String.format("Lag Health: %d%%", getLagHealthPercent());
        } else {
            return String.format("✓ No Lag (%d%%)", getLagHealthPercent());
        }
    }

    /**
     * Reset all statistics
     */
    public void reset() {
        tickDelays.clear();
        actionDelays.clear();
        minorLagSpikes = 0;
        majorLagSpikes = 0;
        severeLagSpikes = 0;
        averageTickDelay = EXPECTED_TICK_MS;
        averageActionDelay = 0;
        isLagging = false;
        totalLagTimeMs = 0;
    }

    /**
     * Get total time spent lagging in ms
     */
    public long getTotalLagTimeMs() {
        return totalLagTimeMs;
    }
}
