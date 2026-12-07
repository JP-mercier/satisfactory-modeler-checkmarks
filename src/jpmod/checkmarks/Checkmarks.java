package jpmod.checkmarks;

import java.awt.AWTEvent;
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Cursor;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Toolkit;
import java.awt.Window;
import java.awt.event.ContainerEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.Area;
import java.awt.geom.Path2D;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.WeakHashMap;
import javax.swing.JComponent;
import javax.swing.JLayeredPane;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPopupMenu;
import javax.swing.JRootPane;
import javax.swing.SwingUtilities;
import javax.swing.Timer;

/**
 * Draws a checkbox in the bottom-right corner of every machine node and
 * remembers which ones are ticked. Everything is drawn on the window's glass
 * pane, so the app's own components and layouts are left untouched.
 */
final class Checkmarks {
    private Checkmarks() {}

    // Obfuscated class names of Satisfactory Modeler (Steam build of 2026-05-13).
    private static final String NODE_CLASS = "satisfactory.modeler.gui.a.d";   // JPanel of one node
    private static final String MODEL_CLASS = "satisfactory.modeler.a.g";      // node model
    private static final String RECIPE_IFACE = "satisfactory.modeler.e.f";     // recipe/name holder

    private static final Set<Container> canvases = Collections.newSetFromMap(new WeakHashMap<>());
    private static final Map<Object, Boolean> checked = new WeakHashMap<>(); // model -> ticked
    private static final Map<Object, String> knownKey = new WeakHashMap<>(); // model -> key last written
    private static Set<String> saved = new TreeSet<>();
    private static Path file;
    private static Path logFile;
    private static int logCount;

    // Reflection handles; null when the app changed and they can't be found.
    private static Field nodeModel, modelX, modelY, modelParent, modelTitle;
    private static Method modelRecipe, recipeName;
    private static boolean reflectionOk;

    private static final Color BOX_BG = new Color(30, 30, 32, 225);
    private static final Color BOX_EDGE = new Color(200, 200, 200);
    private static final Color GREEN = new Color(76, 175, 80);
    private static final Color GREEN_EDGE = new Color(76, 175, 80, 230);

    // ---------------------------------------------------------------- setup

    static void install() {
        try {
            Path dir = installDir();
            file = dir.resolve("checkmarks.txt");
            logFile = dir.resolve("checkmarks.log");
            initReflection();
            load();
            Toolkit.getDefaultToolkit().addAWTEventListener(e -> {
                if (e.getID() == ContainerEvent.COMPONENT_ADDED) {
                    ContainerEvent ce = (ContainerEvent) e;
                    if (isNode(ce.getChild())) canvases.add(ce.getContainer());
                }
            }, AWTEvent.CONTAINER_EVENT_MASK);
            for (Window w : Window.getWindows()) scan(w);
            Timer timer = new Timer(1000, new java.awt.event.ActionListener() {
                int ticks;
                @Override public void actionPerformed(java.awt.event.ActionEvent ev) {
                    ensureOverlays();
                    if (++ticks % 5 == 0) saveIfChanged();
                }
            });
            timer.start();
            ensureOverlays();
            Runtime.getRuntime().addShutdownHook(new Thread(Checkmarks::saveIfChanged, "checkmarks-save"));
        } catch (Throwable t) {
            log("install failed", t);
        }
    }

    private static Path installDir() {
        try {
            Path jar = Paths.get(Checkmarks.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            Path appDir = jar.getParent();                 // ...\Satisfactory Modeler\app
            if (appDir != null && appDir.getParent() != null) return appDir.getParent();
        } catch (Exception ignored) {
        }
        return Paths.get(System.getProperty("user.home"));
    }

    private static void initReflection() {
        try {
            Class<?> node = Class.forName(NODE_CLASS);
            Class<?> model = Class.forName(MODEL_CLASS);
            Class<?> recipe = Class.forName(RECIPE_IFACE);
            nodeModel = node.getField("b");
            modelX = model.getField("b");
            modelY = model.getField("c");
            modelParent = model.getField("d");
            modelTitle = model.getField("h");
            modelRecipe = model.getMethod("a");
            recipeName = recipe.getMethod("b");
            reflectionOk = nodeModel.getType() == model && modelX.getType() == int.class
                    && modelY.getType() == int.class && modelTitle.getType() == String.class
                    && modelRecipe.getReturnType() == recipe && recipeName.getReturnType() == String.class;
            if (!reflectionOk) log("app classes changed: checkmarks will not be saved between sessions", null);
        } catch (Throwable t) {
            reflectionOk = false;
            log("app classes changed: checkmarks will not be saved between sessions", t);
        }
    }

    private static boolean isNode(Component c) {
        return c != null && c.getClass().getName().equals(NODE_CLASS);
    }

    private static void scan(Component c) {
        if (isNode(c) && c.getParent() != null) canvases.add(c.getParent());
        if (c instanceof Container) {
            for (Component child : ((Container) c).getComponents()) scan(child);
        }
    }

    private static void ensureOverlays() {
        for (Container canvas : new ArrayList<>(canvases)) {
            JRootPane root = SwingUtilities.getRootPane(canvas);
            if (root == null) continue;
            Component glass = root.getGlassPane();
            if (!(glass instanceof Overlay)) {
                Overlay o = new Overlay(root);
                root.setGlassPane(o);
                o.setVisible(true);
            } else if (!glass.isVisible()) {
                glass.setVisible(true);
            }
        }
    }

    // ------------------------------------------------------------ state

    private static Object modelOf(Component node) {
        if (!reflectionOk) return node;
        try {
            Object m = nodeModel.get(node);
            return m != null ? m : node;
        } catch (Throwable t) {
            return node;
        }
    }

    static boolean isChecked(Component node) {
        Object model = modelOf(node);
        Boolean b = checked.get(model);
        if (b != null) return b;
        String key = keyOf(model);
        boolean v = key != null && saved.contains(key);
        checked.put(model, v);
        if (key != null) knownKey.put(model, key);
        return v;
    }

    static void setChecked(Component node, boolean value) {
        Object model = modelOf(node);
        isChecked(node); // records the key it was loaded under
        checked.put(model, value);
        saveIfChanged();
    }

    /** "Outpost@-200,-200 > Iron Ingot@300,100"; the outpost title replaces its name@pos when set. */
    private static String keyOf(Object model) {
        if (!reflectionOk || model instanceof Component) return null;
        try {
            StringBuilder sb = new StringBuilder(id(model, false));
            Object p = modelParent.get(model);
            for (int depth = 0; p != null && depth < 32; depth++) {
                sb.insert(0, id(p, true) + " > ");
                p = modelParent.get(p);
            }
            return sb.toString();
        } catch (Throwable t) {
            return null;
        }
    }

    private static String id(Object model, boolean preferTitle) throws Exception {
        if (preferTitle) {
            String title = (String) modelTitle.get(model);
            if (title != null && !title.isBlank()) return "[" + title.strip() + "]";
        }
        Object recipe = modelRecipe.invoke(model);
        String name = recipe == null ? "?" : String.valueOf(recipeName.invoke(recipe));
        return name + "@" + modelX.getInt(model) + "," + modelY.getInt(model);
    }

    private static synchronized void saveIfChanged() {
        if (file == null || !reflectionOk) return;
        try {
            Set<String> next = new TreeSet<>(saved);
            Map<Object, String> updatedKeys = new java.util.HashMap<>();
            for (Map.Entry<Object, Boolean> e : new ArrayList<>(checked.entrySet())) {
                Object model = e.getKey();
                if (model == null) continue;
                String old = knownKey.get(model);
                String now = keyOf(model);
                if (old != null) next.remove(old);
                if (now == null) continue;
                if (Boolean.TRUE.equals(e.getValue())) next.add(now);
                updatedKeys.put(model, now);
            }
            if (next.equals(saved)) {
                knownKey.putAll(updatedKeys);
                return;
            }
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            StringBuilder out = new StringBuilder();
            out.append("# Satisfactory Modeler checkmarks: one ticked node per line (outpost > recipe@x,y)\n");
            for (String k : next) out.append(k).append('\n');
            Files.writeString(tmp, out, StandardCharsets.UTF_8);
            try {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            }
            saved = next;
            knownKey.putAll(updatedKeys);
        } catch (Throwable t) {
            log("save failed", t);
        }
    }

    private static void load() {
        try {
            if (file == null || !Files.exists(file)) return;
            Set<String> s = new TreeSet<>();
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                if (!line.isBlank() && !line.startsWith("#")) s.add(line.strip());
            }
            saved = s;
        } catch (Throwable t) {
            log("load failed", t);
        }
    }

    static void log(String msg, Throwable t) {
        try {
            if (logFile == null || logCount++ > 50) return;
            StringWriter sw = new StringWriter();
            sw.append(LocalDateTime.now().toString()).append("  ").append(msg).append('\n');
            if (t != null) t.printStackTrace(new PrintWriter(sw));
            Files.writeString(logFile, sw.toString(), StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException ignored) {
        }
    }

    // ---------------------------------------------------------- overlay

    static final class Overlay extends JComponent {
        private final JRootPane root;

        Overlay(JRootPane root) {
            this.root = root;
            setOpaque(false);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            MouseAdapter ma = new MouseAdapter() {
                @Override public void mousePressed(MouseEvent e) {
                    Component node = hit(e.getPoint());
                    if (node == null) return;
                    e.consume();
                    if (SwingUtilities.isLeftMouseButton(e)) {
                        setChecked(node, !isChecked(node));
                        repaintNode(node);
                    } else if (SwingUtilities.isRightMouseButton(e)) {
                        showMenu(node, e.getPoint());
                    }
                }
            };
            addMouseListener(ma);
        }

        private void showMenu(Component node, Point at) {
            JPopupMenu menu = new JPopupMenu();
            JMenuItem check = new JMenuItem("Check all nodes in this view");
            check.addActionListener(a -> setAll(node.getParent(), true));
            JMenuItem clear = new JMenuItem("Uncheck all nodes in this view");
            clear.addActionListener(a -> {
                int r = JOptionPane.showConfirmDialog(root, "Uncheck every node in this view?",
                        "Checkmarks", JOptionPane.OK_CANCEL_OPTION);
                if (r == JOptionPane.OK_OPTION) setAll(node.getParent(), false);
            });
            menu.add(check);
            menu.add(clear);
            menu.show(this, at.x, at.y);
        }

        private void setAll(Container canvas, boolean value) {
            if (canvas == null) return;
            for (Component c : canvas.getComponents()) {
                if (isNode(c)) {
                    isChecked(c);
                    checked.put(modelOf(c), value);
                }
            }
            saveIfChanged();
            repaint();
        }

        private void repaintNode(Component node) {
            Rectangle r = SwingUtilities.convertRectangle(node.getParent(), node.getBounds(), this);
            repaint(r.x - 2, r.y - 2, r.width + 4, r.height + 4);
        }

        /** Only the checkbox squares belong to the overlay, so every other click reaches the app. */
        @Override public boolean contains(int x, int y) {
            return hit(new Point(x, y)) != null;
        }

        private List<Component> nodes() {
            List<Component> out = new ArrayList<>();
            for (Container canvas : new ArrayList<>(canvases)) {
                if (!canvas.isShowing() || SwingUtilities.getRootPane(canvas) != root) continue;
                for (Component c : canvas.getComponents()) {
                    if (isNode(c) && c.isShowing()) out.add(c);
                }
            }
            return out;
        }

        /*
         * All sizes are fractions of what the app laid out (the node, its bottom row), never fixed
         * pixel counts, so they follow the canvas zoom and the app's own display scaling.
         */

        /** Width of the green outline: a fixed share of the node. */
        private static int outline(Component node) {
            int m = Math.min(node.getWidth(), node.getHeight());
            return Math.max(2, Math.round(m * 0.03f));
        }

        /**
         * The node's darker bottom row, in node coordinates. The node's CENTER panel has the
         * counts at its SOUTH: a text field on the grey background and, on some nodes, the
         * opaque dark field below it (all BorderLayout). Following SOUTH down ends on that
         * field. Null when there is no dark row or the app's layout is not what we expect.
         */
        private static Rectangle bottomRow(Component node) {
            Component row = borderPart((Container) node, BorderLayout.CENTER);
            if (!(row instanceof Container)) return null;
            for (int depth = 0; depth < 4 && row instanceof Container; depth++) {
                Component next = borderPart((Container) row, BorderLayout.SOUTH);
                if (next == null || !next.isVisible()) break;
                row = next;
            }
            if (depth(row, node) < 2 || !(row instanceof JComponent) || !((JComponent) row).isOpaque()) return null;
            Rectangle r = SwingUtilities.convertRectangle(row.getParent(), row.getBounds(), node);
            if (r.height < 6 || r.height > node.getHeight() / 3 || r.width < node.getWidth() / 3) return null;
            return r;
        }

        private static int depth(Component c, Component ancestor) {
            int d = 0;
            for (; c != null && c != ancestor; c = c.getParent()) d++;
            return c == ancestor ? d : -1;
        }

        private static Component borderPart(Container c, String where) {
            return c.getLayout() instanceof BorderLayout ? ((BorderLayout) c.getLayout()).getLayoutComponent(where) : null;
        }

        /** The checkbox, in node coordinates: fills the bottom row's height, at its right end. */
        private static Rectangle boxInNode(Component node) {
            int w = node.getWidth(), h = node.getHeight();
            int t = outline(node);
            Rectangle row = bottomRow(node);
            if (row != null) {
                int top = row.y;
                int bottom = Math.min(row.y + row.height, h - t);  // keep clear of the green outline
                int right = Math.min(row.x + row.width, w - t);
                int pad = Math.max(1, Math.round((bottom - top) * 0.12f));
                int s = bottom - top - 2 * pad;
                return new Rectangle(right - pad - s, top + pad, s, s);
            }
            int s = Math.round(Math.min(w, h) * 0.15f);           // layout not recognised: old placement
            int pad = Math.max(2, s / 4);
            return new Rectangle(w - s - pad, h - s - pad, s, s);
        }

        private static boolean boxFits(Component node) {
            int s = boxInNode(node).width;
            return s >= 7 && Math.min(node.getWidth(), node.getHeight()) >= s * 3;
        }

        private Rectangle box(Component node) {
            Rectangle b = boxInNode(node);
            b.setLocation(SwingUtilities.convertPoint(node, b.x, b.y, this));
            return b;
        }

        private Rectangle visible(Component node) {
            Rectangle v = ((JComponent) node).getVisibleRect();
            return SwingUtilities.convertRectangle(node, v, this);
        }

        /**
         * Overlay-space rectangles of everything painted on top of this node: other nodes and
         * the app's own menus/popups (which live in a transparent layer), Swing menus, etc.
         * Siblings with a lower index are painted above; transparent containers are looked
         * through and only their opaque contents count.
         */
        private List<Rectangle> blockers(Component node) {
            List<Rectangle> out = new ArrayList<>();
            JLayeredPane top = root.getLayeredPane();
            Component child = node;
            Container parent = node.getParent();
            while (parent != null) {
                Rectangle nodeInParent = SwingUtilities.convertRectangle(node.getParent(), node.getBounds(), parent);
                for (Component s : parent.getComponents()) {
                    if (s == child) break;
                    if (s.isVisible() && s.getBounds().intersects(nodeInParent)) {
                        collectSolid(s, SwingUtilities.convertRectangle(parent, nodeInParent, s), out);
                    }
                }
                if (parent == top || parent instanceof Window) break;
                child = parent;
                parent = parent.getParent();
            }
            return out;
        }

        /** Adds the opaque parts of c that intersect area (area is in c's coordinates). */
        private void collectSolid(Component c, Rectangle area, List<Rectangle> out) {
            boolean solid = !(c instanceof JComponent) || ((JComponent) c).isOpaque();
            if (solid) {
                out.add(SwingUtilities.convertRectangle(c, new Rectangle(0, 0, c.getWidth(), c.getHeight()), this));
                return;
            }
            if (!(c instanceof Container)) return;
            for (Component k : ((Container) c).getComponents()) {
                if (k.isVisible() && k.getBounds().intersects(area)) {
                    Rectangle inK = new Rectangle(area);
                    inK.translate(-k.getX(), -k.getY());
                    collectSolid(k, inK, out);
                }
            }
        }

        private static boolean inAny(List<Rectangle> rects, Point p) {
            for (Rectangle r : rects) if (r.contains(p)) return true;
            return false;
        }

        private Component hit(Point p) {
            for (Component node : nodes()) {
                if (!boxFits(node)) continue;
                Rectangle b = box(node);
                int slack = Math.max(2, b.width / 10);
                b.grow(slack, slack);
                if (b.contains(p) && visible(node).contains(p) && !inAny(blockers(node), p)) return node;
            }
            return null;
        }

        @Override protected void paintComponent(Graphics g) {
            Rectangle clip = g.getClipBounds();
            for (Component node : nodes()) {
                Rectangle vis = visible(node);
                if (vis.isEmpty() || (clip != null && !clip.intersects(vis))) continue;
                List<Rectangle> above = blockers(node);
                Area area = new Area(vis);
                for (Rectangle r : above) area.subtract(new Area(r));
                if (area.isEmpty()) continue;
                Rectangle b = box(node);
                boolean on = isChecked(node);
                Graphics2D g2 = (Graphics2D) g.create();
                try {
                    g2.clip(area);
                    g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                    if (on) {
                        int t = outline(node);
                        Rectangle n = SwingUtilities.convertRectangle(node.getParent(), node.getBounds(), this);
                        g2.setColor(GREEN_EDGE);
                        g2.setStroke(new BasicStroke(t));
                        g2.drawRect(n.x + t / 2, n.y + t / 2, n.width - t, n.height - t);
                    }
                    if (boxFits(node)) paintBox(g2, b, on);
                } finally {
                    g2.dispose();
                }
            }
        }

        private static void paintBox(Graphics2D g2, Rectangle b, boolean on) {
            int arc = Math.max(3, b.width / 4);
            g2.setColor(on ? GREEN : BOX_BG);
            g2.fillRoundRect(b.x, b.y, b.width, b.height, arc, arc);
            g2.setStroke(new BasicStroke(Math.max(1f, b.width / 12f)));
            g2.setColor(on ? GREEN.darker() : BOX_EDGE);
            g2.drawRoundRect(b.x, b.y, b.width - 1, b.height - 1, arc, arc);
            if (on) {
                Path2D tick = new Path2D.Float();
                tick.moveTo(b.x + b.width * 0.22, b.y + b.height * 0.52);
                tick.lineTo(b.x + b.width * 0.42, b.y + b.height * 0.72);
                tick.lineTo(b.x + b.width * 0.78, b.y + b.height * 0.30);
                g2.setColor(Color.WHITE);
                g2.setStroke(new BasicStroke(Math.max(1.5f, b.width / 7f), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g2.draw(tick);
            }
        }
    }
}
