// Viktor.java - Complete revised structure

package com.plebsscripts.viktor.core;

import com.plebsscripts.viktor.config.*;
import com.plebsscripts.viktor.coord.JsonCoordinator;
import com.plebsscripts.viktor.coord.SafeCoordinator;
import com.plebsscripts.viktor.ge.*;
import com.plebsscripts.viktor.limits.*;
import com.plebsscripts.viktor.notify.DiscordNotifier;
import com.plebsscripts.viktor.ui.AppGUI;
import com.plebsscripts.viktor.ui.ItemTableModel;
import com.plebsscripts.viktor.util.Logs;
import com.plebsscripts.viktor.util.WorldDetector;
import com.plebsscripts.viktor.monitor.BanRateTracker;
import org.dreambot.api.script.AbstractScript;
import org.dreambot.api.script.ScriptManifest;
import org.dreambot.api.script.Category;
import java.awt.*;
import java.io.File;
import java.util.List;
import java.util.Map;

@ScriptManifest(
        author = "Plebs Scripts",
        name = "Viktor GE Flipper",
        description = "CSV-driven GE flipper with coordinator support",
        version = 1.0,
        category = Category.MONEYMAKING
)
public class Viktor extends AbstractScript {
    private Settings settings;
    private StateMachine state;
    private AppGUI gui;
    private com.plebsscripts.viktor.ui.OnPaintOverlay overlay;
    private ProfitTracker profit;
    private HotReloader hotReloader;
    private File dataDir;
    private BanRateTracker banTracker;

    // Flag to track if we've initialized after Start button
    private boolean initialized = false;
    private long lastBanTrackerUpdate = 0;

    @Override
    public void onStart() {
        Logs.info("Viktor starting...");

        // Setup data directory
        dataDir = new File("data");
        dataDir.mkdirs();

        // Load settings
        settings = SettingsStore.loadOrDefault(dataDir);

        // Load profiles
        Map<String, Settings> profiles = Profiles.loadAll(dataDir);
        Profiles.createDefaultIfNeeded(dataDir);

        // Create empty table model
        ItemTableModel tm = new ItemTableModel();

        // Create GUI on Swing thread
        final Settings finalSettings = settings;
        final Map<String, Settings> finalProfiles = profiles;

        javax.swing.SwingUtilities.invokeLater(() -> {
            gui = new AppGUI(finalSettings, finalProfiles, tm);
            gui.open();
        });

        // Wait for GUI to be created
        Logs.info("Waiting for GUI to initialize...");
        int waitCount = 0;
        while (gui == null && waitCount < 50) {
            try {
                Thread.sleep(100);
                waitCount++;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                Logs.error("GUI initialization interrupted");
                return;
            }
        }

        if (gui == null) {
            Logs.error("GUI failed to initialize!");
            return;
        }

        Logs.info("GUI ready! Waiting for user to load CSV and press Start...");
        // DON'T WAIT HERE - let onLoop handle it
    }

    @Override
    public int onLoop() {
        // If not initialized yet, check if user clicked Start
        if (!initialized) {
            if (gui != null && gui.isStartRequested()) {
                Logs.info("Start button pressed! Initializing bot...");
                initializeBot();
                initialized = true;
            }
            return 1000; // Check every second
        }

        // Normal operation
        if (state == null) {
            Logs.warn("State machine failed to initialize!");
            return 1000;
        }

        // Update GUI with live stats
        if (gui != null && profit != null) {
            gui.setLiveStats(profit.summary());
        }

        // Update ban tracker periodically (every 60 seconds)
        if (banTracker != null && profit != null) {
            long now = System.currentTimeMillis();
            if (now - lastBanTrackerUpdate > 60000) { // 60 seconds
                String currentItem = state.getCurrentItem() != null ? state.getCurrentItem().itemName : "None";
                banTracker.updateSessionStats(
                    profit.getTotalTrades(),
                    profit.getTotalProfit(),
                    currentItem
                );

                // Track lag spikes from state machine
                if (state.getLagDetector() != null) {
                    int lagSpikes = state.getLagDetector().getTotalLagSpikes();
                    // Only record if we have new lag spikes since last check
                    // This is simplified - you could track deltas if needed
                }

                banTracker.persist();

                // Check if periodic report should be sent to analytics webhook
                banTracker.checkPeriodicReport();

                lastBanTrackerUpdate = now;
            }
        }

        // Main state machine tick
        return state.tick();
    }

    /**
     * Initialize bot AFTER user clicks Start
     */
    /**
     * Initialize bot AFTER user clicks Start
     */
    /**
     * Initialize bot AFTER user clicks Start
     */
    private void initializeBot() {
        try {
            Logs.info("Capturing settings from GUI...");
            gui.captureSettings();

            // Get items from GUI table
            List<ItemConfig> items = gui.getItemsModel().getItems();

            // CRITICAL: Check if items are loaded
            if (items == null || items.isEmpty()) {
                Logs.error("No items loaded! Please load CSV or Pastebin first.");

                // Show error dialog to user
                javax.swing.SwingUtilities.invokeLater(() -> {
                    javax.swing.JOptionPane.showMessageDialog(
                            null,
                            "No items loaded!\n\nPlease:\n1. Load a CSV file, OR\n2. Enter a Pastebin URL\n3. Then click Start again",
                            "Viktor Error",
                            javax.swing.JOptionPane.ERROR_MESSAGE
                    );

                    // Reset GUI state so user can try again
                    gui.setStatus("ERROR: No items loaded");
                });

                // Reset start button state (need to add method to AppGUI)
                initialized = false;
                return; // Exit initialization
            }

            // Validate items have required data
            int invalidItems = 0;
            for (ItemConfig ic : items) {
                if (ic.itemName == null || ic.itemName.isEmpty()) {
                    invalidItems++;
                    Logs.warn("Skipping invalid item (no name)");
                } else if (ic.estBuy <= 0 || ic.estSell <= 0) {
                    invalidItems++;
                    Logs.warn("Skipping " + ic.itemName + " (invalid prices)");
                }
            }

            if (invalidItems > 0) {
                Logs.warn("Removed " + invalidItems + " invalid items from queue");
            }

            // If ALL items invalid, stop
            if (items.size() - invalidItems == 0) {
                Logs.error("All items invalid! Cannot start bot.");

                javax.swing.SwingUtilities.invokeLater(() -> {
                    javax.swing.JOptionPane.showMessageDialog(
                            null,
                            "All loaded items are invalid!\n\nCheck your CSV file format:\n" +
                                    "- Must have item_name, est_buy_price, est_sell_price columns\n" +
                                    "- Prices must be > 0",
                            "Viktor Error",
                            javax.swing.JOptionPane.ERROR_MESSAGE
                    );

                    gui.setStatus("ERROR: Invalid CSV data");
                });

                initialized = false;
                return;
            }

            // Check world type and warn if risky
            String worldType = WorldDetector.getWorldType();
            Logs.info("World Type: " + worldType + " (World " + WorldDetector.getCurrentWorldNumber() + ")");

            if (WorldDetector.isHighRiskOrPvp()) {
                Logs.warn("⚠️  HIGH RISK WORLD DETECTED!");

                int choice = javax.swing.JOptionPane.showConfirmDialog(
                        null,
                        "You are on a HIGH RISK or PvP world!\n\n" +
                                "This is dangerous for botting.\n\n" +
                                "Hop to safe world?",
                        "World Warning",
                        javax.swing.JOptionPane.YES_NO_OPTION,
                        javax.swing.JOptionPane.WARNING_MESSAGE
                );

                if (choice == javax.swing.JOptionPane.YES_OPTION) {
                    Logs.info("Hopping to safe world...");
                    if (WorldDetector.hopToP2P()) {
                        Logs.info("Successfully hopped to safe world");
                        try { Thread.sleep(3000); } catch (InterruptedException e) {}
                    } else {
                        Logs.error("Failed to hop worlds!");
                    }
                }
            }

            if (WorldDetector.isF2P()) {
                Logs.warn("F2P world detected - some items may not be tradeable!");
            }

            Logs.info("Personalizing " + items.size() + " items for " + settings.getAccountName() + "...");

            // Personalize items for this account
            items = ConfigPersonalizer.personalizeForAccount(items, settings.getAccountName());
            items = ConfigPersonalizer.filterUnprofitable(items);

            Logs.info("Loaded " + items.size() + " personalized items");

            // Final check after personalization
            if (items.isEmpty()) {
                Logs.error("No profitable items after personalization!");

                javax.swing.SwingUtilities.invokeLater(() -> {
                    javax.swing.JOptionPane.showMessageDialog(
                            null,
                            "No profitable items found!\n\n" +
                                    "All items filtered out due to:\n" +
                                    "- Negative margins after GE tax\n" +
                                    "- Below minimum profit threshold\n\n" +
                                    "Try loading different items.",
                            "Viktor Error",
                            javax.swing.JOptionPane.ERROR_MESSAGE
                    );

                    gui.setStatus("ERROR: No profitable items");
                });

                initialized = false;
                return;
            }

            // Update table with personalized items
            gui.getItemsModel().setItems(items);

            // Setup hot reloader (if enabled)
            if (settings.hotReload != null && settings.hotReload.enabled &&
                    settings.hotReload.pastebinUrl != null && !settings.hotReload.pastebinUrl.isEmpty()) {

                HotReloader.PastebinReloader pastebinReloader = new HotReloader.PastebinReloader(
                        settings.hotReload.pastebinUrl,
                        new HotReloader.Callback() {
                            public void onReload(List<ItemConfig> newItems) {
                                Logs.info("Pastebin CSV reloaded - personalizing " + newItems.size() + " items");

                                List<ItemConfig> personalized = ConfigPersonalizer.personalizeForAccount(
                                        newItems, settings.getAccountName()
                                );
                                personalized = ConfigPersonalizer.filterUnprofitable(personalized);

                                if (state != null) {
                                    state.updateItems(personalized);
                                }

                                if (gui != null && gui.getItemsModel() != null) {
                                    gui.getItemsModel().setItems(personalized);
                                }
                            }
                        },
                        settings.hotReload.checkIntervalSeconds * 1000L
                );

                pastebinReloader.start();
                Logs.info("Pastebin hot reloader started");
            }

            // Initialize JSON-based coordinator
            JsonCoordinator jsonCoord = null;

            if (settings.enableCoordinator) {
                String coordPath = new File(dataDir, "coordination.json").getAbsolutePath();
                jsonCoord = new JsonCoordinator(coordPath, settings.getAccountName());
                Logs.info("✓ JSON Coordinator enabled: " + coordPath);
            } else {
                Logs.info("Coordinator disabled in settings");
            }

            SafeCoordinator coord = new SafeCoordinator(settings.getAccountName());
            LimitTracker limits = LimitStore.loadForAccount(dataDir, settings.getAccountName());
            DiscordNotifier notify = DiscordNotifier.fromSettings(settings);
            profit = new ProfitTracker();

            // Initialize ban tracker with analytics webhook if configured
            String analyticsWebhook = (settings.analytics != null && settings.analytics.enabled) ?
                settings.analytics.webhookUrl : null;
            banTracker = new BanRateTracker(settings.getAccountName(), analyticsWebhook);

            GEApiDreamBotAdapter geAdapter = GEApiDreamBotAdapter.instance();
            GENavigator nav = new GENavigator();
            GEOffers offers = new GEOffers(geAdapter, notify);

            AntiBan antiBan = new AntiBan(settings);
            HumanBehavior humanBehavior = new HumanBehavior(antiBan);

            offers.setHumanBehavior(humanBehavior);
            offers.setAntiBan(antiBan);
            offers.setProfitTracker(profit);

            MarginProbe probe = new MarginProbe(settings, geAdapter, notify, profit);
            PriceModel price = new PriceModel();
            InventoryBanking bank = new InventoryBanking();
            Timers timers = new Timers();

            // Create GE interaction handler with SmartMouse
            com.plebsscripts.viktor.ge.GEInteractionHandler geHandler =
                    new com.plebsscripts.viktor.ge.GEInteractionHandler();

            // Create state machine
            state = new StateMachine(
                    settings, items, coord, limits,
                    nav, offers, probe, price, bank,
                    antiBan, timers, notify, profit, jsonCoord,
                    geHandler
            );

            // Setup overlay
            overlay = new com.plebsscripts.viktor.ui.OnPaintOverlay(state, profit, limits);

            // Start state machine
            state.start();

            Logs.info("Viktor initialized successfully!");
            Logs.info("═══════════════════════════════════════");
            Logs.info("  Items: " + items.size() + " (personalized)");
            Logs.info("  World: " + WorldDetector.getWorldInfo());
            Logs.info("  Coordinator: " + (jsonCoord != null ? "Enabled (JSON)" : "Local only"));
            Logs.info("  Discord: " + (notify != null ? "Enabled" : "Disabled"));
            Logs.info("  Anti-Ban: Enhanced Gaussian timing");
            Logs.info("  Human Behavior: Mistake simulation enabled");
            Logs.info("  SmartMouse: Bezier curves + overshooting");
            Logs.info("═══════════════════════════════════════");

        } catch (Exception e) {
            Logs.error("Initialization failed: " + e.getMessage());
            e.printStackTrace();

            // Show error to user
            javax.swing.SwingUtilities.invokeLater(() -> {
                javax.swing.JOptionPane.showMessageDialog(
                        null,
                        "Bot initialization failed!\n\n" +
                                "Error: " + e.getMessage() + "\n\n" +
                                "Check console for details.",
                        "Viktor Error",
                        javax.swing.JOptionPane.ERROR_MESSAGE
                );

                gui.setStatus("ERROR: Initialization failed");
            });

            initialized = false;
        }
    }



    @Override
    public void onExit() {
        Logs.info("Viktor stopping...");

        // Stop hot reloader
        if (hotReloader != null) {
            hotReloader.stop();
        }

        // Save state
        if (state != null && dataDir != null) {
            LimitStore.saveForAccount(dataDir, settings.getAccountName(), state.getLimitTracker());
        }

        if (settings != null && dataDir != null) {
            SettingsStore.save(dataDir, settings);
        }

        // Save ban tracking data
        if (banTracker != null && profit != null) {
            String currentItem = state != null && state.getCurrentItem() != null ?
                state.getCurrentItem().itemName : "None";
            banTracker.updateSessionStats(
                profit.getTotalTrades(),
                profit.getTotalProfit(),
                currentItem
            );
            banTracker.persist();

            // Send shutdown report to analytics webhook
            banTracker.sendShutdownReport();

            Logs.info("Ban rate data saved to: " + banTracker.getReportFilePath());
            Logs.info(banTracker.getSummaryStats());
        }

        // Log lag statistics
        if (state != null && state.getLagDetector() != null) {
            Logs.info(state.getLagDetector().getDetailedStats());
        }

        // Log final stats
        if (profit != null) {
            Logs.info(profit.detailedSummary());
        }

        Logs.info("Viktor stopped. Goodbye!");
    }

    @Override
    public void onPaint(Graphics g) {
        if (overlay != null) {
            overlay.paint(g);
        }
    }
}