package com.plebsscripts.viktor.ui;

import com.plebsscripts.viktor.core.StateMachine;
import com.plebsscripts.viktor.core.ProfitTracker;
import com.plebsscripts.viktor.config.ItemConfig;
import com.plebsscripts.viktor.limits.LimitTracker;
import com.plebsscripts.viktor.util.Logs;
import org.dreambot.api.methods.widget.Widget;
import org.dreambot.api.methods.widget.Widgets;
import org.dreambot.api.wrappers.widgets.WidgetChild;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.time.Duration;
import java.time.Instant;
import java.text.DecimalFormat;

/**
 * Custom Viktor paint anchored to game interface
 * Modern tabbed interface with multiple views
 */
public class OnPaintOverlay {
    private final StateMachine state;
    private final ProfitTracker profit;
    private final LimitTracker limits;
    private final long startTime = System.currentTimeMillis();

    private final DecimalFormat df0 = new DecimalFormat("#,##0");

    // Tab system
    private Tab currentTab = Tab.OVERVIEW;
    private Rectangle[] tabBounds = new Rectangle[Tab.values().length];
    private int overlayX = 10;
    private int overlayY = 345;

    // Fonts
    private final Font headerFont = new Font("Verdana", Font.BOLD, 27);
    private final Font subHeaderFont = new Font("Verdana", Font.BOLD, 14);
    private final Font dataFont = new Font("Verdana", Font.PLAIN, 12);
    private final Font tabFont = new Font("Verdana", Font.BOLD, 11);

    // Modern color scheme
    private final Color headerWhite = new Color(255, 255, 255);
    private final Color headerGold = new Color(225, 188, 23);
    private final Color bgDark = new Color(20, 20, 25, 230);
    private final Color bgDarker = new Color(15, 15, 18, 240);
    private final Color accentGold = new Color(225, 188, 23);
    private final Color tabActive = new Color(225, 188, 23, 200);
    private final Color tabInactive = new Color(60, 60, 70, 180);
    private final Color tabHover = new Color(80, 80, 90, 200);

    // Background (optional - can load image or draw rectangle)
    private BufferedImage background = null;

    // Tab definitions
    public enum Tab {
        OVERVIEW("Overview"),
        ANALYTICS("Analytics"),
        ITEMS("Top Items");

        private final String displayName;
        Tab(String displayName) {
            this.displayName = displayName;
        }

        public String getDisplayName() {
            return displayName;
        }
    }

    public OnPaintOverlay(StateMachine state, ProfitTracker profit, LimitTracker limits) {
        this.state = state;
        this.profit = profit;
        this.limits = limits;

        // Load custom background image
        loadBackgroundImage();
    }

    /**
     * Load background image from file
     * Tries multiple locations:
     * 1. data/paint_bg.png (recommended)
     * 2. ~/Downloads/paint_bg.png
     * 3. ./paint_bg.png (script folder)
     */
    private void loadBackgroundImage() {
        String[] imagePaths = {
                "data/paint_bg.png",                                    // Recommended location
                System.getProperty("user.home") + "/Downloads/paint_bg.png", // Your Downloads folder
                "paint_bg.png"                                          // Script folder
        };

        for (String path : imagePaths) {
            try {
                java.io.File imgFile = new java.io.File(path);
                if (imgFile.exists()) {
                    background = javax.imageio.ImageIO.read(imgFile);
                    Logs.info("Loaded paint background from: " + path);
                    return;
                }
            } catch (Exception e) {
                // Try next path
            }
        }

        Logs.info("No custom background image found - using solid background");
    }

    public void paint(Graphics g) {
        Graphics2D g2 = (Graphics2D) g;
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

        // Try to anchor to widget (positioned to NOT cover chatbox)
        int posX = 10;
        int posY = 345;

        try {
            Widget chatWidget = Widgets.getWidget(162);
            if (chatWidget != null) {
                WidgetChild child = chatWidget.getChild(0);
                if (child != null && child.isVisible()) {
                    // Position ABOVE the chatbox to not cover it
                    posX = child.getX();
                    posY = child.getY() - 260; // Move up to avoid covering chat
                }
            }
        } catch (Exception e) {
            posY = 90; // Safe default position
        }

        // Store for click detection
        overlayX = posX;
        overlayY = posY;

        // === MODERN BACKGROUND ===
        // Main container with gradient
        GradientPaint gradient = new GradientPaint(
            posX, posY, bgDarker,
            posX, posY + 240, bgDark
        );
        g2.setPaint(gradient);
        g2.fillRoundRect(posX, posY, 500, 240, 12, 12);

        // Outer gold border
        g2.setColor(accentGold);
        g2.setStroke(new BasicStroke(2.5f));
        g2.drawRoundRect(posX, posY, 500, 240, 12, 12);

        // Subtle inner glow
        g2.setColor(new Color(225, 188, 23, 40));
        g2.setStroke(new BasicStroke(1f));
        g2.drawRoundRect(posX + 2, posY + 2, 496, 236, 10, 10);

        // === HEADER ===
        g2.setFont(headerFont);
        g2.setColor(headerWhite);
        g2.drawString("Plebs", posX + 8, posY + 30);
        g2.setColor(headerGold);
        g2.drawString("VIKTOR", posX + 83, posY + 30);

        g2.setColor(new Color(200, 200, 200));
        g2.setFont(subHeaderFont);
        g2.drawString("GE Flipper", posX + 263, posY + 30);

        // === TABS ===
        drawTabs(g2, posX, posY);

        // === TAB CONTENT ===
        int contentY = posY + 75;
        switch (currentTab) {
            case OVERVIEW:
                drawOverviewTab(g2, posX, contentY);
                break;
            case ANALYTICS:
                drawAnalyticsTab(g2, posX, contentY);
                break;
            case ITEMS:
                drawItemsTab(g2, posX, contentY);
                break;
        }
    }

    private void drawTabs(Graphics2D g2, int posX, int posY) {
        int tabY = posY + 40;
        int tabWidth = 160;
        int tabHeight = 28;
        int tabX = posX + 10;

        Tab[] tabs = Tab.values();
        for (int i = 0; i < tabs.length; i++) {
            Tab tab = tabs[i];
            boolean isActive = tab == currentTab;

            // Store bounds for click detection
            tabBounds[i] = new Rectangle(tabX, tabY, tabWidth, tabHeight);

            // Tab background with rounded top corners
            if (isActive) {
                // Active tab - gold gradient
                GradientPaint tabGradient = new GradientPaint(
                    tabX, tabY, new Color(225, 188, 23, 220),
                    tabX, tabY + tabHeight, new Color(200, 168, 20, 200)
                );
                g2.setPaint(tabGradient);
            } else {
                // Inactive tab
                g2.setColor(tabInactive);
            }

            g2.fillRoundRect(tabX, tabY, tabWidth, tabHeight, 8, 8);

            // Tab border
            if (isActive) {
                g2.setColor(new Color(255, 215, 50));
                g2.setStroke(new BasicStroke(1.5f));
            } else {
                g2.setColor(new Color(100, 100, 110, 150));
                g2.setStroke(new BasicStroke(1f));
            }
            g2.drawRoundRect(tabX, tabY, tabWidth, tabHeight, 8, 8);

            // Tab text
            g2.setFont(tabFont);
            g2.setColor(isActive ? new Color(30, 30, 35) : new Color(200, 200, 200));

            FontMetrics fm = g2.getFontMetrics();
            int textWidth = fm.stringWidth(tab.getDisplayName());
            int textX = tabX + (tabWidth - textWidth) / 2;
            int textY = tabY + ((tabHeight - fm.getHeight()) / 2) + fm.getAscent();

            g2.drawString(tab.getDisplayName(), textX, textY);

            tabX += tabWidth + 5;
        }
    }

    private void drawOverviewTab(Graphics2D g2, int posX, int contentY) {
        g2.setFont(dataFont);
        g2.setColor(Color.WHITE);

        int col1X = posX + 20;
        int col2X = posX + 200;
        int col3X = posX + 360;
        int rowHeight = 25;

        // Column 1 - General Stats
        g2.setColor(accentGold);
        g2.setFont(new Font("Verdana", Font.BOLD, 11));
        g2.drawString("PERFORMANCE", col1X, contentY);

        g2.setFont(dataFont);
        g2.setColor(Color.WHITE);
        g2.drawString("Runtime: " + formatElapsed(System.currentTimeMillis() - startTime), col1X, contentY + 25);
        g2.drawString("Total Profit: " + formatGp(profit.getRealizedGp()), col1X, contentY + 50);

        long gph = profit.getGpPerHour();
        Color gphColor = gph > 0 ? new Color(0, 220, 100) : Color.WHITE;
        g2.setColor(gphColor);
        g2.drawString("GP/Hour: " + formatGp(gph), col1X, contentY + 75);

        // Column 2 - Trade Stats
        g2.setColor(accentGold);
        g2.setFont(new Font("Verdana", Font.BOLD, 11));
        g2.drawString("TRADES", col2X, contentY);

        g2.setFont(dataFont);
        g2.setColor(Color.WHITE);
        g2.drawString("Buys: " + profit.getTotalBuys(), col2X, contentY + 25);
        g2.drawString("Sells: " + profit.getTotalSells(), col2X, contentY + 50);

        double avgMargin = profit.getAvgMarginPercent();
        String marginStr = String.format("Avg Margin: %.2f%%", avgMargin);
        Color marginColor = avgMargin > 0 ? new Color(0, 220, 100) : new Color(255, 150, 0);
        g2.setColor(marginColor);
        g2.drawString(marginStr, col2X, contentY + 75);

        // Column 3 - Current Status
        g2.setColor(accentGold);
        g2.setFont(new Font("Verdana", Font.BOLD, 11));
        g2.drawString("STATUS", col3X, contentY);

        g2.setFont(dataFont);
        g2.setColor(Color.WHITE);

        ItemConfig cur = state != null ? state.getCurrentItem() : null;
        String phase = state != null ? formatPhase(state.getPhase()) : "Idle";
        String item = cur != null ? cur.itemName : "—";

        g2.drawString("Phase: " + phase, col3X, contentY + 25);
        g2.drawString("Item: " + truncate(item, 12), col3X, contentY + 50);

        if (limits != null && limits.getBlockedCount() > 0) {
            g2.setColor(new Color(255, 150, 0));
            g2.drawString("Blocked: " + limits.getBlockedCount(), col3X, contentY + 75);
        } else {
            g2.setColor(new Color(0, 220, 100));
            g2.drawString("All clear", col3X, contentY + 75);
        }

        // Current margin indicator at bottom
        if (cur != null) {
            g2.setColor(new Color(100, 100, 110, 100));
            g2.fillRoundRect(posX + 15, contentY + 110, 470, 35, 8, 8);

            int margin = cur.getSellPrice() - cur.getBuyPrice();
            String marginText = margin >= 0 ? "+" + df0.format(margin) : df0.format(margin);
            Color curMarginColor = margin > 0 ? new Color(0, 255, 100) : new Color(255, 80, 80);

            g2.setFont(new Font("Verdana", Font.PLAIN, 11));
            g2.setColor(new Color(180, 180, 180));
            g2.drawString("Current Item Margin:", posX + 25, contentY + 130);

            g2.setFont(new Font("Verdana", Font.BOLD, 14));
            g2.setColor(curMarginColor);
            g2.drawString(marginText + " gp", posX + 180, contentY + 131);
        }
    }

    private void drawAnalyticsTab(Graphics2D g2, int posX, int contentY) {
        g2.setFont(dataFont);

        long totalBuyGp = profit.getTotalBuys() > 0 ?
            (long)(profit.getTotalBuys() * profit.getAvgBuyPrice()) : 0;
        long totalSellGp = profit.getTotalSells() > 0 ?
            (long)(profit.getTotalSells() * profit.getAvgSellPrice()) : 0;

        // Trading volume section
        g2.setColor(accentGold);
        g2.setFont(new Font("Verdana", Font.BOLD, 11));
        g2.drawString("TRADING VOLUME", posX + 20, contentY);

        g2.setFont(dataFont);
        g2.setColor(Color.WHITE);
        g2.drawString("Total Spent: " + formatGp(totalBuyGp), posX + 20, contentY + 25);
        g2.drawString("Total Earned: " + formatGp(totalSellGp), posX + 20, contentY + 50);

        long netProfit = totalSellGp - totalBuyGp;
        Color profitColor = netProfit > 0 ? new Color(0, 220, 100) : new Color(255, 150, 0);
        g2.setColor(profitColor);
        g2.drawString("Net Profit: " + formatGp(netProfit), posX + 20, contentY + 75);

        // Performance metrics
        g2.setColor(accentGold);
        g2.setFont(new Font("Verdana", Font.BOLD, 11));
        g2.drawString("EFFICIENCY", posX + 270, contentY);

        g2.setFont(dataFont);
        g2.setColor(Color.WHITE);

        double avgBuy = profit.getAvgBuyPrice();
        double avgSell = profit.getAvgSellPrice();
        g2.drawString("Avg Buy: " + formatGp((long)avgBuy), posX + 270, contentY + 25);
        g2.drawString("Avg Sell: " + formatGp((long)avgSell), posX + 270, contentY + 50);

        double roi = totalBuyGp > 0 ? ((double)(totalSellGp - totalBuyGp) / totalBuyGp) * 100 : 0;
        String roiStr = String.format("ROI: %.2f%%", roi);
        Color roiColor = roi > 0 ? new Color(0, 220, 100) : new Color(255, 150, 0);
        g2.setColor(roiColor);
        g2.drawString(roiStr, posX + 270, contentY + 75);

        // Best item showcase
        String bestItem = getBestItem();
        if (!bestItem.equals("—")) {
            g2.setColor(new Color(100, 100, 110, 100));
            g2.fillRoundRect(posX + 15, contentY + 110, 470, 35, 8, 8);

            g2.setFont(new Font("Verdana", Font.PLAIN, 11));
            g2.setColor(new Color(180, 180, 180));
            g2.drawString("Best Performing Item:", posX + 25, contentY + 130);

            g2.setFont(new Font("Verdana", Font.BOLD, 12));
            g2.setColor(new Color(0, 255, 100));
            g2.drawString(truncate(bestItem, 40), posX + 180, contentY + 131);
        }
    }

    private void drawItemsTab(Graphics2D g2, int posX, int contentY) {
        g2.setColor(accentGold);
        g2.setFont(new Font("Verdana", Font.BOLD, 11));
        g2.drawString("TOP ITEMS BY PROFIT", posX + 20, contentY);

        java.util.Map<String, ProfitTracker.ItemStats> stats = profit.getItemStats();
        if (stats == null || stats.isEmpty()) {
            g2.setFont(dataFont);
            g2.setColor(new Color(150, 150, 150));
            g2.drawString("No item data yet...", posX + 20, contentY + 35);
            return;
        }

        // Sort items by profit
        java.util.List<java.util.Map.Entry<String, ProfitTracker.ItemStats>> sorted =
            new java.util.ArrayList<>(stats.entrySet());
        sorted.sort((a, b) -> Long.compare(b.getValue().getProfit(), a.getValue().getProfit()));

        int yPos = contentY + 30;
        int rank = 1;

        for (int i = 0; i < Math.min(5, sorted.size()); i++) {
            java.util.Map.Entry<String, ProfitTracker.ItemStats> entry = sorted.get(i);
            ProfitTracker.ItemStats itemStats = entry.getValue();
            long itemProfit = itemStats.getProfit();

            if (itemProfit <= 0) continue;

            // Rank number
            g2.setFont(new Font("Verdana", Font.BOLD, 12));
            g2.setColor(new Color(180, 180, 180));
            g2.drawString(rank + ".", posX + 25, yPos);

            // Item name
            g2.setFont(dataFont);
            g2.setColor(Color.WHITE);
            g2.drawString(truncate(entry.getKey(), 25), posX + 45, yPos);

            // Profit (right aligned)
            String profitStr = "+" + formatGp(itemProfit);
            FontMetrics fm = g2.getFontMetrics();
            int profitWidth = fm.stringWidth(profitStr);

            g2.setColor(new Color(0, 220, 100));
            g2.setFont(new Font("Verdana", Font.BOLD, 11));
            g2.drawString(profitStr, posX + 450 - profitWidth, yPos);

            // Trade count
            String tradeStr = itemStats.getBuys() + "b / " + itemStats.getSells() + "s";
            g2.setFont(new Font("Verdana", Font.PLAIN, 10));
            g2.setColor(new Color(150, 150, 150));
            g2.drawString(tradeStr, posX + 300, yPos);

            yPos += 28;
            rank++;
        }
    }

    /**
     * Handle mouse clicks for tab switching
     * Call this from the main script's mouse listener
     */
    public void handleClick(int x, int y) {
        for (int i = 0; i < tabBounds.length; i++) {
            if (tabBounds[i] != null && tabBounds[i].contains(x, y)) {
                currentTab = Tab.values()[i];
                Logs.info("Switched to tab: " + currentTab.getDisplayName());
                break;
            }
        }
    }

    // === Helper Methods ===

    private String formatElapsed(long ms) {
        long seconds = ms / 1000;
        long minutes = seconds / 60;
        long hours = minutes / 60;

        minutes %= 60;
        seconds %= 60;

        if (hours > 0) {
            return String.format("%02d:%02d:%02d", hours, minutes, seconds);
        }
        return String.format("%02d:%02d", minutes, seconds);
    }

    private String formatGp(long gp) {
        if (gp >= 1_000_000_000) {
            return String.format("%.2fB", gp / 1_000_000_000.0);
        } else if (gp >= 1_000_000) {
            return String.format("%.2fM", gp / 1_000_000.0);
        } else if (gp >= 10_000) {
            return String.format("%.1fK", gp / 1_000.0);
        }
        return df0.format(gp);
    }

    private String formatPhase(Object phase) {
        if (phase == null) return "Idle";
        String p = phase.toString();

        switch (p) {
            case "IDLE": return "Idle";
            case "WALK_TO_GE": return "Walking";
            case "PROBE": return "Probing";
            case "BUY_BULK": return "Buying";
            case "SELL_BULK": return "Selling";
            case "BANKING": return "Banking";
            case "COOLDOWN": return "Cooldown";
            case "ROTATE": return "Rotating";
            default: return p;
        }
    }

    private String truncate(String str, int maxLen) {
        if (str == null) return "—";
        return str.length() > maxLen ? str.substring(0, maxLen) + "..." : str;
    }

    private int getItemCount() {
        try {
            return state.getCurrentItem() != null ? 1 : 0;
        } catch (Exception e) {
            return 0;
        }
    }

    private String getBestItem() {
        try {
            Map<String, ProfitTracker.ItemStats> stats = profit.getItemStats();
            if (stats == null || stats.isEmpty()) {
                return "—";
            }

            String bestItem = null;
            long bestProfit = Long.MIN_VALUE;

            for (Map.Entry<String, ProfitTracker.ItemStats> entry : stats.entrySet()) {
                long itemProfit = entry.getValue().getProfit();
                if (itemProfit > bestProfit) {
                    bestProfit = itemProfit;
                    bestItem = entry.getKey();
                }
            }

            if (bestItem != null && bestProfit > 0) {
                return bestItem + " (+" + formatGp(bestProfit) + ")";
            }
            return "—";
        } catch (Exception e) {
            return "—";
        }
    }
}