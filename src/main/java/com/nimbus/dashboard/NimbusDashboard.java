package com.nimbus.dashboard;

import com.nimbus.client.RespClient;

import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.SwingUtilities;
import javax.swing.WindowConstants;
import javax.swing.border.EmptyBorder;
import javax.swing.table.DefaultTableModel;
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridLayout;
import java.awt.RenderingHints;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Live monitoring UI for a running Nimbus server. Uses Swing because it
 * ships inside every JDK — the whole project stays javac-and-java only.
 *
 * Architecture note: the dashboard is deliberately just another RESP
 * client. It learns everything through INFO / KEYS / TYPE / TTL, the same
 * way redis-cli or any monitoring tool would — no backdoor into server
 * internals. Polling runs on a background executor; Swing is only touched
 * on the Event Dispatch Thread via invokeLater.
 */
public final class NimbusDashboard {

    private static final Color BG = new Color(24, 26, 32);
    private static final Color PANEL = new Color(34, 37, 46);
    private static final Color ACCENT = new Color(97, 175, 239);
    private static final Color TEXT = new Color(220, 223, 228);
    private static final Color OK_GREEN = new Color(120, 200, 120);
    private static final Color ERR_RED = new Color(224, 108, 117);

    private final String host;
    private final int port;

    private final JLabel statusValue = statLabel("connecting...");
    private final JLabel uptimeValue = statLabel("-");
    private final JLabel keysValue = statLabel("-");
    private final JLabel commandsValue = statLabel("-");
    private final JLabel opsValue = statLabel("-");
    private final DefaultTableModel tableModel =
            new DefaultTableModel(new Object[]{"Key", "Type", "TTL"}, 0) {
                @Override
                public boolean isCellEditable(int row, int column) {
                    return false;
                }
            };
    private final Sparkline sparkline = new Sparkline();

    private RespClient client;
    private long lastTotalCommands = -1;
    private long lastPollMillis = -1;

    public NimbusDashboard(String host, int port) {
        this.host = host;
        this.port = port;
    }

    public static void main(String[] args) {
        String host = args.length > 0 ? args[0] : "127.0.0.1";
        int port = args.length > 1 ? Integer.parseInt(args[1]) : 6380;
        NimbusDashboard dashboard = new NimbusDashboard(host, port);
        SwingUtilities.invokeLater(dashboard::show);
        ScheduledExecutorService poller = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread thread = new Thread(r, "dashboard-poller");
            thread.setDaemon(true);
            return thread;
        });
        poller.scheduleAtFixedRate(dashboard::poll, 0, 1, TimeUnit.SECONDS);
    }

    private void show() {
        JFrame frame = new JFrame("Nimbus Dashboard — " + host + ":" + port);
        frame.setDefaultCloseOperation(WindowConstants.EXIT_ON_CLOSE);
        frame.setSize(760, 560);
        frame.setLocationByPlatform(true);

        JPanel root = new JPanel(new BorderLayout(12, 12));
        root.setBackground(BG);
        root.setBorder(new EmptyBorder(12, 12, 12, 12));

        JPanel statsRow = new JPanel(new GridLayout(1, 5, 10, 0));
        statsRow.setOpaque(false);
        statsRow.add(statCard("STATUS", statusValue));
        statsRow.add(statCard("UPTIME", uptimeValue));
        statsRow.add(statCard("KEYS", keysValue));
        statsRow.add(statCard("COMMANDS", commandsValue));
        statsRow.add(statCard("OPS/SEC", opsValue));
        root.add(statsRow, BorderLayout.NORTH);

        JTable table = new JTable(tableModel);
        table.setBackground(PANEL);
        table.setForeground(TEXT);
        table.setGridColor(BG);
        table.setRowHeight(24);
        table.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 13));
        table.getTableHeader().setBackground(BG);
        table.getTableHeader().setForeground(ACCENT);
        JScrollPane scroll = new JScrollPane(table);
        scroll.getViewport().setBackground(PANEL);
        scroll.setBorder(null);
        root.add(scroll, BorderLayout.CENTER);

        sparkline.setPreferredSize(new Dimension(0, 110));
        root.add(sparkline, BorderLayout.SOUTH);

        frame.setContentPane(root);
        frame.setVisible(true);
    }

    /** Runs on the poller thread; never touches Swing directly. */
    private void poll() {
        try {
            if (client == null) {
                client = new RespClient(host, port);
            }
            String info = (String) client.command("INFO");
            long uptime = parseInfoLong(info, "uptime_seconds");
            long total = parseInfoLong(info, "total_commands_processed");
            long keys = parseInfoLong(info, "keys");

            long now = System.currentTimeMillis();
            double opsPerSec = 0;
            if (lastTotalCommands >= 0 && now > lastPollMillis) {
                opsPerSec = (total - lastTotalCommands) * 1000.0 / (now - lastPollMillis);
            }
            lastTotalCommands = total;
            lastPollMillis = now;

            List<Object> keyList = asList(client.command("KEYS", "*"));
            List<Object[]> rows = new ArrayList<>();
            for (Object keyObj : keyList) {
                String key = String.valueOf(keyObj);
                String type = String.valueOf(client.command("TYPE", key));
                long ttl = (Long) client.command("TTL", key);
                rows.add(new Object[]{key, type, ttl == -1 ? "none" : ttl + "s"});
            }
            rows.sort((a, b) -> String.valueOf(a[0]).compareTo(String.valueOf(b[0])));

            final double ops = opsPerSec;
            SwingUtilities.invokeLater(() -> {
                statusValue.setText("connected");
                statusValue.setForeground(OK_GREEN);
                uptimeValue.setText(formatUptime(uptime));
                keysValue.setText(String.valueOf(keys));
                commandsValue.setText(String.valueOf(total));
                opsValue.setText(String.format("%.0f", ops));
                sparkline.add(ops);
                tableModel.setRowCount(0);
                for (Object[] row : rows) {
                    tableModel.addRow(row);
                }
            });
        } catch (IOException | RuntimeException e) {
            if (client != null) {
                client.close();
                client = null;
            }
            lastTotalCommands = -1;
            SwingUtilities.invokeLater(() -> {
                statusValue.setText("disconnected");
                statusValue.setForeground(ERR_RED);
            });
        }
    }

    private static long parseInfoLong(String info, String field) {
        for (String line : info.split("\r\n")) {
            if (line.startsWith(field + ":")) {
                return Long.parseLong(line.substring(field.length() + 1).trim());
            }
        }
        return 0;
    }

    @SuppressWarnings("unchecked")
    private static List<Object> asList(Object reply) {
        return reply instanceof List ? (List<Object>) reply : List.of();
    }

    private static String formatUptime(long seconds) {
        return String.format("%dh %02dm %02ds", seconds / 3600, (seconds % 3600) / 60, seconds % 60);
    }

    private static JLabel statLabel(String text) {
        JLabel label = new JLabel(text, JLabel.CENTER);
        label.setForeground(TEXT);
        label.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 18));
        return label;
    }

    private static JPanel statCard(String title, JLabel value) {
        JPanel card = new JPanel(new BorderLayout());
        card.setBackground(PANEL);
        card.setBorder(new EmptyBorder(10, 10, 10, 10));
        JLabel heading = new JLabel(title, JLabel.CENTER);
        heading.setForeground(ACCENT);
        heading.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 11));
        card.add(heading, BorderLayout.NORTH);
        card.add(value, BorderLayout.CENTER);
        return card;
    }

    /** Last 60 ops/sec samples drawn as a filled line chart with Java2D. */
    private static final class Sparkline extends JPanel {

        private final Deque<Double> samples = new ArrayDeque<>();

        Sparkline() {
            setBackground(PANEL);
        }

        void add(double value) {
            if (samples.size() >= 60) {
                samples.pollFirst();
            }
            samples.addLast(value);
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            Graphics2D g2 = (Graphics2D) g;
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setColor(ACCENT);
            g2.drawString("ops/sec (last 60s)", 10, 16);
            if (samples.size() < 2) return;

            double max = 1;
            for (double sample : samples) {
                max = Math.max(max, sample);
            }
            int w = getWidth() - 20;
            int h = getHeight() - 30;
            int n = samples.size();
            int[] xs = new int[n];
            int[] ys = new int[n];
            int i = 0;
            for (double sample : samples) {
                xs[i] = 10 + (int) ((long) i * w / Math.max(1, n - 1));
                ys[i] = 22 + h - (int) (sample / max * h);
                i++;
            }
            g2.setStroke(new BasicStroke(2f));
            g2.drawPolyline(xs, ys, n);
        }
    }
}
