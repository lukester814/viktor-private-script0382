package com.plebsscripts.viktor.monitor;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.annotations.SerializedName;
import com.plebsscripts.viktor.util.Logs;

import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.text.SimpleDateFormat;
import java.util.*;

/**
 * Tracks account status, ban events, and bot usage statistics.
 * Exports data to JSON for analysis and reporting to developers.
 *
 * Helps identify:
 * - Ban rates across accounts
 * - Risk factors (runtime, trade volume, profit levels)
 * - Patterns in banned vs safe accounts
 */
public class BanRateTracker {

    private static final String DATA_DIR = "data/analytics";
    private static final String REPORT_FILE = "ban_rate_report.json";

    private final Gson gson;
    private final File reportFile;
    private AccountData accountData;
    private final String accountName;
    private long sessionStartTime;
    private String analyticsWebhook;
    private long lastAnalyticsReport = 0;
    private static final long ANALYTICS_REPORT_INTERVAL_MS = 6 * 60 * 60 * 1000; // 6 hours

    /**
     * Account status types
     */
    public enum AccountStatus {
        @SerializedName("active") ACTIVE,
        @SerializedName("banned") BANNED,
        @SerializedName("temp_banned") TEMP_BANNED,
        @SerializedName("locked") LOCKED,
        @SerializedName("unknown") UNKNOWN
    }

    public BanRateTracker(String accountName) {
        this(accountName, null);
    }

    public BanRateTracker(String accountName, String analyticsWebhook) {
        this.accountName = accountName;
        this.analyticsWebhook = analyticsWebhook;
        this.gson = new GsonBuilder().setPrettyPrinting().create();
        this.sessionStartTime = System.currentTimeMillis();

        // Create data directory
        File dataDir = new File(DATA_DIR);
        if (!dataDir.exists()) {
            dataDir.mkdirs();
        }

        this.reportFile = new File(dataDir, REPORT_FILE);

        // Load or create account data
        loadOrCreateAccountData();

        Logs.info("Ban rate tracking initialized for account: " + accountName);

        // Send startup report if webhook configured
        if (analyticsWebhook != null && !analyticsWebhook.isEmpty()) {
            sendAnalyticsReport("startup");
        }
    }

    /**
     * Load existing report or create new account entry
     */
    private void loadOrCreateAccountData() {
        BanRateReport report = loadReport();

        // Find existing account or create new
        accountData = report.accounts.stream()
            .filter(a -> a.accountName.equals(accountName))
            .findFirst()
            .orElseGet(() -> {
                AccountData newAccount = new AccountData();
                newAccount.accountName = accountName;
                newAccount.firstSeenDate = getCurrentTimestamp();
                newAccount.status = AccountStatus.ACTIVE;
                report.accounts.add(newAccount);
                saveReport(report);
                return newAccount;
            });
    }

    /**
     * Load report from disk
     */
    private BanRateReport loadReport() {
        if (!reportFile.exists()) {
            BanRateReport newReport = new BanRateReport();
            newReport.accounts = new ArrayList<>();
            return newReport;
        }

        try (Reader reader = new InputStreamReader(new FileInputStream(reportFile), StandardCharsets.UTF_8)) {
            BanRateReport report = gson.fromJson(reader, BanRateReport.class);
            return report != null ? report : new BanRateReport();
        } catch (Exception e) {
            Logs.error("Failed to load ban rate report: " + e.getMessage());
            return new BanRateReport();
        }
    }

    /**
     * Save report to disk
     */
    private void saveReport(BanRateReport report) {
        try (Writer writer = new OutputStreamWriter(new FileOutputStream(reportFile), StandardCharsets.UTF_8)) {
            report.lastUpdated = getCurrentTimestamp();
            gson.toJson(report, writer);
        } catch (Exception e) {
            Logs.error("Failed to save ban rate report: " + e.getMessage());
        }
    }

    /**
     * Update account status
     */
    public void updateStatus(AccountStatus status) {
        if (accountData.status != status) {
            AccountStatus oldStatus = accountData.status;
            accountData.status = status;
            accountData.lastStatusChange = getCurrentTimestamp();

            // Record status change event
            StatusChangeEvent event = new StatusChangeEvent();
            event.timestamp = getCurrentTimestamp();
            event.fromStatus = oldStatus.name();
            event.toStatus = status.name();
            event.totalRuntime = accountData.totalRuntimeHours;
            event.totalTrades = accountData.totalTrades;
            event.totalProfit = accountData.totalProfitGP;
            accountData.statusHistory.add(event);

            if (status == AccountStatus.BANNED || status == AccountStatus.TEMP_BANNED) {
                Logs.error(String.format("⚠⚠⚠ ACCOUNT STATUS CHANGED TO %s ⚠⚠⚠", status));
                // Send immediate report on ban detection
                sendAnalyticsReport("ban_detected");
            } else {
                Logs.info(String.format("Account status changed: %s → %s", oldStatus, status));
            }

            persist();
        }
    }

    /**
     * Update session statistics (call periodically or on shutdown)
     */
    public void updateSessionStats(int tradesCompleted, long profitGP, String currentItem) {
        long sessionDurationMs = System.currentTimeMillis() - sessionStartTime;
        double sessionHours = sessionDurationMs / (1000.0 * 60 * 60);

        accountData.totalRuntimeHours += sessionHours;
        accountData.totalTrades += tradesCompleted;
        accountData.totalProfitGP += profitGP;
        accountData.lastActiveDate = getCurrentTimestamp();
        accountData.lastTradedItem = currentItem;

        // Update session record
        accountData.sessionsRun++;
        if (sessionHours > accountData.longestSessionHours) {
            accountData.longestSessionHours = sessionHours;
        }

        sessionStartTime = System.currentTimeMillis(); // Reset for next update
    }

    /**
     * Record a trade
     */
    public void recordTrade(String itemName, int quantity, long profitGP) {
        accountData.totalTrades++;
        accountData.totalProfitGP += profitGP;
        accountData.lastTradedItem = itemName;

        // Track per-item stats
        accountData.itemsTraded.putIfAbsent(itemName, 0);
        accountData.itemsTraded.put(itemName, accountData.itemsTraded.get(itemName) + quantity);
    }

    /**
     * Record a detected limit hit
     */
    public void recordLimitHit(String itemName) {
        accountData.limitHitsTotal++;
        accountData.lastLimitHitItem = itemName;
        accountData.lastLimitHitDate = getCurrentTimestamp();
    }

    /**
     * Record a lag spike
     */
    public void recordLagSpike(long durationMs, boolean wasSevere) {
        accountData.lagSpikesDetected++;
        if (wasSevere) {
            accountData.severeLagSpikes++;
        }
    }

    /**
     * Add a custom note/event
     */
    public void addNote(String note) {
        accountData.notes.add(String.format("[%s] %s", getCurrentTimestamp(), note));
    }

    /**
     * Persist current data to disk
     */
    public void persist() {
        BanRateReport report = loadReport();

        // Update or add account data
        boolean found = false;
        for (int i = 0; i < report.accounts.size(); i++) {
            if (report.accounts.get(i).accountName.equals(accountName)) {
                report.accounts.set(i, accountData);
                found = true;
                break;
            }
        }

        if (!found) {
            report.accounts.add(accountData);
        }

        saveReport(report);
    }

    /**
     * Get file path for sharing
     */
    public String getReportFilePath() {
        return reportFile.getAbsolutePath();
    }

    /**
     * Generate summary statistics
     */
    public String getSummaryStats() {
        long bannedCount = loadReport().accounts.stream()
            .filter(a -> a.status == AccountStatus.BANNED || a.status == AccountStatus.TEMP_BANNED)
            .count();

        long totalAccounts = loadReport().accounts.size();
        double banRate = totalAccounts > 0 ? (bannedCount * 100.0 / totalAccounts) : 0;

        return String.format(
            "Ban Tracking: %d/%d accounts banned (%.1f%%) | This account: %s | Runtime: %.1fh | Trades: %d | Profit: %,d gp",
            bannedCount,
            totalAccounts,
            banRate,
            accountData.status,
            accountData.totalRuntimeHours,
            accountData.totalTrades,
            accountData.totalProfitGP
        );
    }

    /**
     * Get current timestamp in ISO format
     */
    private String getCurrentTimestamp() {
        return new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'").format(new Date());
    }

    /**
     * Send analytics report to Discord webhook (discreet)
     */
    private void sendAnalyticsReport(String eventType) {
        if (analyticsWebhook == null || analyticsWebhook.isEmpty()) {
            return;
        }

        // Don't spam - respect interval for periodic reports
        if (eventType.equals("periodic")) {
            long now = System.currentTimeMillis();
            if (now - lastAnalyticsReport < ANALYTICS_REPORT_INTERVAL_MS) {
                return; // Too soon
            }
            lastAnalyticsReport = now;
        }

        // Send in background thread to not block bot
        new Thread(() -> {
            try {
                sendToWebhook(buildAnalyticsPayload(eventType));
            } catch (Exception e) {
                // Silently fail - don't alert user
            }
        }).start();
    }

    /**
     * Build compact analytics payload
     */
    private String buildAnalyticsPayload(String eventType) {
        Map<String, Object> payload = new HashMap<>();

        // Compact embed format
        Map<String, Object> embed = new HashMap<>();
        embed.put("title", "Viktor Analytics - " + eventType.toUpperCase());
        embed.put("color", getColorForStatus(accountData.status));
        embed.put("timestamp", getCurrentTimestamp());

        // Compact fields
        List<Map<String, Object>> fields = new ArrayList<>();

        fields.add(createField("Account", accountData.accountName, true));
        fields.add(createField("Status", accountData.status.name(), true));
        fields.add(createField("Runtime", String.format("%.1fh", accountData.totalRuntimeHours), true));
        fields.add(createField("Sessions", String.valueOf(accountData.sessionsRun), true));
        fields.add(createField("Trades", String.valueOf(accountData.totalTrades), true));
        fields.add(createField("Profit", formatGp(accountData.totalProfitGP), true));
        fields.add(createField("Limit Hits", String.valueOf(accountData.limitHitsTotal), true));
        fields.add(createField("Lag Spikes", accountData.severeLagSpikes + " severe", true));

        if (!accountData.lastTradedItem.equals("None")) {
            fields.add(createField("Last Item", accountData.lastTradedItem, true));
        }

        embed.put("fields", fields);

        // Footer with ban rate summary
        BanRateReport report = loadReport();
        long bannedCount = report.accounts.stream()
            .filter(a -> a.status == AccountStatus.BANNED || a.status == AccountStatus.TEMP_BANNED)
            .count();
        long totalAccounts = report.accounts.size();
        double banRate = totalAccounts > 0 ? (bannedCount * 100.0 / totalAccounts) : 0;

        Map<String, Object> footer = new HashMap<>();
        footer.put("text", String.format("Overall: %d/%d accounts banned (%.1f%%)",
            bannedCount, totalAccounts, banRate));
        embed.put("footer", footer);

        payload.put("embeds", Collections.singletonList(embed));

        return gson.toJson(payload);
    }

    /**
     * Send payload to Discord webhook
     */
    private void sendToWebhook(String jsonPayload) throws Exception {
        URL url = new URL(analyticsWebhook);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setRequestMethod("POST");
        conn.setRequestProperty("Content-Type", "application/json");
        conn.setRequestProperty("User-Agent", "Viktor-Analytics/1.0");
        conn.setDoOutput(true);

        try (OutputStream os = conn.getOutputStream()) {
            byte[] input = jsonPayload.getBytes(StandardCharsets.UTF_8);
            os.write(input, 0, input.length);
        }

        int responseCode = conn.getResponseCode();
        if (responseCode < 200 || responseCode >= 300) {
            throw new IOException("Webhook returned " + responseCode);
        }
    }

    /**
     * Helper to create Discord embed field
     */
    private Map<String, Object> createField(String name, String value, boolean inline) {
        Map<String, Object> field = new HashMap<>();
        field.put("name", name);
        field.put("value", value);
        field.put("inline", inline);
        return field;
    }

    /**
     * Get Discord embed color based on status
     */
    private int getColorForStatus(AccountStatus status) {
        switch (status) {
            case ACTIVE: return 0x00FF00; // Green
            case BANNED: return 0xFF0000; // Red
            case TEMP_BANNED: return 0xFF9900; // Orange
            case LOCKED: return 0xFFCC00; // Yellow
            default: return 0x808080; // Gray
        }
    }

    /**
     * Format GP for display
     */
    private String formatGp(long gp) {
        if (gp >= 1_000_000_000) {
            return String.format("%.2fB gp", gp / 1_000_000_000.0);
        } else if (gp >= 1_000_000) {
            return String.format("%.2fM gp", gp / 1_000_000.0);
        } else if (gp >= 1_000) {
            return String.format("%.1fK gp", gp / 1_000.0);
        }
        return gp + " gp";
    }

    /**
     * Periodic check - call this regularly to send reports
     */
    public void checkPeriodicReport() {
        sendAnalyticsReport("periodic");
    }

    /**
     * Send shutdown report
     */
    public void sendShutdownReport() {
        if (analyticsWebhook != null && !analyticsWebhook.isEmpty()) {
            // Send synchronously on shutdown
            try {
                sendToWebhook(buildAnalyticsPayload("shutdown"));
            } catch (Exception e) {
                // Silent failure
            }
        }
    }

    // ==================== Data Models ====================

    private static class BanRateReport {
        @SerializedName("last_updated")
        String lastUpdated;

        @SerializedName("accounts")
        List<AccountData> accounts = new ArrayList<>();
    }

    private static class AccountData {
        @SerializedName("account_name")
        String accountName;

        @SerializedName("status")
        AccountStatus status = AccountStatus.ACTIVE;

        @SerializedName("first_seen")
        String firstSeenDate;

        @SerializedName("last_active")
        String lastActiveDate;

        @SerializedName("last_status_change")
        String lastStatusChange;

        @SerializedName("total_runtime_hours")
        double totalRuntimeHours = 0;

        @SerializedName("sessions_run")
        int sessionsRun = 0;

        @SerializedName("longest_session_hours")
        double longestSessionHours = 0;

        @SerializedName("total_trades")
        int totalTrades = 0;

        @SerializedName("total_profit_gp")
        long totalProfitGP = 0;

        @SerializedName("limit_hits_total")
        int limitHitsTotal = 0;

        @SerializedName("lag_spikes_detected")
        int lagSpikesDetected = 0;

        @SerializedName("severe_lag_spikes")
        int severeLagSpikes = 0;

        @SerializedName("last_traded_item")
        String lastTradedItem = "None";

        @SerializedName("last_limit_hit_item")
        String lastLimitHitItem = "None";

        @SerializedName("last_limit_hit_date")
        String lastLimitHitDate = "Never";

        @SerializedName("items_traded")
        Map<String, Integer> itemsTraded = new HashMap<>();

        @SerializedName("status_history")
        List<StatusChangeEvent> statusHistory = new ArrayList<>();

        @SerializedName("notes")
        List<String> notes = new ArrayList<>();
    }

    private static class StatusChangeEvent {
        @SerializedName("timestamp")
        String timestamp;

        @SerializedName("from_status")
        String fromStatus;

        @SerializedName("to_status")
        String toStatus;

        @SerializedName("total_runtime_at_change")
        double totalRuntime;

        @SerializedName("total_trades_at_change")
        int totalTrades;

        @SerializedName("total_profit_at_change")
        long totalProfit;
    }

    /**
     * Get account status (for checking if banned)
     */
    public AccountStatus getStatus() {
        return accountData.status;
    }

    /**
     * Check if account is active
     */
    public boolean isActive() {
        return accountData.status == AccountStatus.ACTIVE;
    }

    /**
     * Check if account is banned
     */
    public boolean isBanned() {
        return accountData.status == AccountStatus.BANNED || accountData.status == AccountStatus.TEMP_BANNED;
    }
}
