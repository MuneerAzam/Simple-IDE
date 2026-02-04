// --- Imports ---
import javax.swing.*;
import javax.swing.tree.*; // For JTree and related classes
import javax.swing.event.*; // For JTree listeners and DocumentListener
import javax.swing.text.BadLocationException; // Added for error highlighting offset calculation
import javax.swing.undo.*;
import java.awt.*;
import java.awt.event.*;
import java.io.*;
import java.nio.charset.StandardCharsets; // For UTF-8 encoding
import java.util.*;
import java.util.List; // Explicit import for List
import java.util.concurrent.TimeUnit; // For process timeout
import java.util.regex.Matcher; // For command splitting
import java.util.regex.Pattern; // For command splitting pattern

import org.fife.ui.rsyntaxtextarea.*;
import org.fife.ui.rtextarea.*;
// Use SearchContext/Engine directly from rtextarea package for manual find/replace
import org.fife.ui.rtextarea.SearchContext;
import org.fife.ui.rtextarea.SearchEngine;
import org.fife.ui.rtextarea.SearchResult;

import com.formdev.flatlaf.FlatLightLaf;

// Import Action type for Key Bindings and EditorKit actions
import javax.swing.Action;
import javax.swing.ActionMap;

// --- Language Configuration Record ---
/**
 * Holds configuration for compiling and running a specific language.
 * Placeholders: %source% = full path to source file (quoted)
 *               %dir% = directory containing the source file (quoted)
 *               %basename% = filename without extension
 *               %output% = full path to output executable (quoted) - calculated
 */
record LanguageConfig(String compileCommandPattern, String runCommandPattern, String outputExtension, boolean needsCompilation) {}

// --- Main IDE Class ---
public class IDE1 extends JFrame implements ActionListener {

    // --- Member Variables ---
    JFrame f;
    JTabbedPane tp; // Editor tabs
    JMenuBar mb;
    JMenu m1, m2, m3, m4; // File, Edit, View, Run
    JMenuItem mi1, mi2, mi3, mi4, mi5, mi6, mi7, mi8, mi9, mi10, mi11, mi12, mi13, mi14,
              miOpenFolder, miToggleLineWrap, miToggleWhitespace, miGoToLine, miToggleComment; // Menu items
    JFileChooser fc; // File chooser dialog
    JTree fileTree; // File explorer tree
    DefaultTreeModel treeModel; // Data model for the file tree
    JSplitPane splitPane; // Horizontal split (tree/editor)
    JSplitPane mainVerticalSplitPane; // Vertical split (main/console)
    JTextArea console; // Output console area
    Map<Component, UndoManager> undoManagers = new HashMap<>(); // Key: RTextScrollPane
    Map<Component, File> tabFiles = new HashMap<>();            // Key: RTextScrollPane
    Map<Component, Boolean> tabDirtyState = new HashMap<>();    // Key: RTextScrollPane
    Font globalFont = new Font("Monospaced", Font.PLAIN, 16); // Default editor font
    int untitledCount = 1; // Counter for new untitled files
    JPanel statusBar; // Panel for status bar at the bottom
    JLabel statusLabel; // Label within the status bar
    JButton stopProcessButton; // Button to stop running process
    CompileRunWorker currentWorker = null; // Currently running background task

    // Map to hold language configurations (extension -> config)
    private final Map<String, LanguageConfig> languageConfigs = new HashMap<>();

    // --- Constructor ---
    public IDE1() {
        f = new JFrame("Simple IDE");
        f.setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE); // Handle close manually
        f.setSize(1200, 800); // Adjusted size for file tree
        f.setLocationRelativeTo(null); // Center on screen

        initializeLanguageConfigs(); // Populate language configurations FIRST

        // Handle window closing event
        f.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                handleExit();
            }
        });

        // --- UI Component Setup ---

        // 1. Editor Tabbed Pane
        tp = new JTabbedPane();
        // Add ChangeListener to update status bar when tab changes
        tp.addChangeListener(e -> updateStatusBar());

        // 2. File Tree
        createFileTree(); // Initialize fileTree and treeModel
        JScrollPane treeScrollPane = new JScrollPane(fileTree);
        treeScrollPane.setMinimumSize(new Dimension(150, 100)); // Min width for tree

        // 3. Horizontal Split Pane (Tree vs Editor)
        splitPane = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, treeScrollPane, tp);
        splitPane.setDividerLocation(250); // Initial width for tree
        splitPane.setOneTouchExpandable(true); // Little arrows to collapse/expand

        // 4. Console Area
        console = new JTextArea(10, 80); // Initial size hints
        console.setEditable(false);
        console.setFont(new Font("Monospaced", Font.PLAIN, 14));
        console.setBackground(Color.DARK_GRAY.darker());
        console.setForeground(Color.LIGHT_GRAY);
        console.setCaretColor(Color.WHITE);
        console.setMargin(new Insets(5, 5, 5, 5));
        JScrollPane consolePane = new JScrollPane(console);
        consolePane.setMinimumSize(new Dimension(100, 50)); // Min height for console

        // 4a. Console Toolbar (with Clear and Stop buttons)
        JToolBar consoleToolbar = new JToolBar();
        consoleToolbar.setFloatable(false); // Prevent toolbar dragging
        JButton clearConsoleButton = new JButton("Clear"); // Simpler text
        clearConsoleButton.setIcon(UIManager.getIcon("InternalFrame.closeIcon"));
        clearConsoleButton.setToolTipText("Clear Console Output");
        clearConsoleButton.addActionListener(e -> console.setText(""));
        stopProcessButton = new JButton("Stop");
        stopProcessButton.setIcon(UIManager.getIcon("OptionPane.errorIcon"));
        stopProcessButton.setToolTipText("Stop Running Process");
        stopProcessButton.setEnabled(false); // Initially disabled
        stopProcessButton.addActionListener(e -> stopCurrentProcess());
        consoleToolbar.add(clearConsoleButton);
        consoleToolbar.addSeparator();
        consoleToolbar.add(stopProcessButton);
        
        // Panel to hold toolbar and console scrollpane
        JPanel consolePanel = new JPanel(new BorderLayout());
        consolePanel.add(consoleToolbar, BorderLayout.NORTH);
        consolePanel.add(consolePane, BorderLayout.CENTER);

        // 5. Vertical Split Pane (Top Area vs Console)
        mainVerticalSplitPane = new JSplitPane(JSplitPane.VERTICAL_SPLIT);
        mainVerticalSplitPane.setTopComponent(splitPane);      // Tree/Editor pane on top
        mainVerticalSplitPane.setBottomComponent(consolePanel); // Console (with toolbar) on bottom
        mainVerticalSplitPane.setOneTouchExpandable(true);
        mainVerticalSplitPane.setResizeWeight(1.0); // Top component (editor) gets resize priority

        // 6. Add main split pane to Frame
        f.add(mainVerticalSplitPane, BorderLayout.CENTER);

        // 7. Status Bar Setup
        statusBar = new JPanel(new FlowLayout(FlowLayout.LEFT, 5, 2)); // Left aligned, padding
        statusLabel = new JLabel(" "); // Initial text
        statusBar.add(statusLabel);
        statusBar.setBorder(BorderFactory.createEtchedBorder()); // Add a subtle border
        f.add(statusBar, BorderLayout.SOUTH); // Add status bar to the bottom

        // 8. Menu Bar
        setupMenuBar(); // Encapsulated menu setup

        // --- Initial State ---
        addNewTab("Untitled " + untitledCount); // Add the first blank tab

        // --- Finalize Frame ---
        f.setVisible(true); // Make the frame visible

        // Set initial vertical divider location *after* frame is visible and sized
        SwingUtilities.invokeLater(() -> {
            int initialFrameHeight = mainVerticalSplitPane.getHeight();
            // Start console about 200px from bottom, ensure top has at least 150px
            mainVerticalSplitPane.setDividerLocation(Math.max(initialFrameHeight - 200, 150));
            updateStatusBar(); // Update status bar with initial state
        });
    }

    // --- Initialize Language Configurations ---
    private void initializeLanguageConfigs() {
        // Quotes around paths are important for ProcessBuilder if paths might contain spaces
        String os = System.getProperty("os.name").toLowerCase();
        boolean isWindows = os.contains("win");
        String cOutExt = isWindows ? ".exe" : ""; // Executable extension for C/C++

        // Java
        languageConfigs.put(".java", new LanguageConfig(
            "javac \"%source%\"",                   // Compile command
            "java -cp \"%dir%\" %basename%",        // Run command (uses class name)
            ".class",                               // Output (intermediate)
            true));                                 // Needs compilation

        // C (using GCC) - Assumes gcc is in PATH
        languageConfigs.put(".c", new LanguageConfig(
            "gcc -o \"%output%\" \"%source%\" -lm", // Compile command (added -lm for math library link)
            "\"%output%\"",                         // Run command (runs the executable)
            cOutExt,                                // Output extension
            true));                                 // Needs compilation

        // C++ (using G++) - Assumes g++ is in PATH
        languageConfigs.put(".cpp", new LanguageConfig(
            "g++ -o \"%output%\" \"%source%\"",     // Compile command
            "\"%output%\"",                         // Run command
            cOutExt,                                // Output extension
            true));                                 // Needs compilation
        languageConfigs.put(".cc", languageConfigs.get(".cpp")); // Alias
        languageConfigs.put(".cxx", languageConfigs.get(".cpp")); // Alias

        // Python - Assumes python is in PATH
        languageConfigs.put(".py", new LanguageConfig(
            null,                                   // No separate compile command
            "python \"%source%\"",                  // Run command (runs the source directly)
            "",                                     // No specific output file extension needed for run
            false));                                // No compilation step

        // Shell Script (Linux/macOS) - Might need 'sh' or others depending on script
         if (!isWindows) {
             languageConfigs.put(".sh", new LanguageConfig(
                 null,
                 "bash \"%source%\"",
                 "",
                 false));
         }
         // Batch Script (Windows)
         if (isWindows) {
             languageConfigs.put(".bat", new LanguageConfig(null, "\"%source%\"", "", false));
             languageConfigs.put(".cmd", languageConfigs.get(".bat"));
         }

        System.out.println("Initialized language configs: " + languageConfigs.keySet());
    }

    // --- Menu Bar Setup ---
    private void setupMenuBar() {
        mb = new JMenuBar();
        m1 = new JMenu("File"); 
        m2 = new JMenu("Edit"); 
        m3 = new JMenu("View"); 
        m4 = new JMenu("Run");
        
        mi1 = new JMenuItem("New", UIManager.getIcon("FileView.fileIcon"));
        miOpenFolder = new JMenuItem("Open Folder...", UIManager.getIcon("FileView.directoryIcon"));
        mi2 = new JMenuItem("Open File...", UIManager.getIcon("FileView.fileIcon"));
        mi3 = new JMenuItem("Save", UIManager.getIcon("FileView.floppyDriveIcon"));
        mi4 = new JMenuItem("Save As...");
        mi5 = new JMenuItem("Print");
        mi6 = new JMenuItem("Exit");
        mi7 = new JMenuItem("Undo");
        mi8 = new JMenuItem("Cut");
        mi9 = new JMenuItem("Copy");
        mi10 = new JMenuItem("Paste");
        mi11 = new JMenuItem("Find");
        mi12 = new JMenuItem("Replace");
        miGoToLine = new JMenuItem("Go To Line...");
        miToggleComment = new JMenuItem("Toggle Comment");
        mi13 = new JMenuItem("Font...");
        miToggleLineWrap = new JMenuItem("Toggle Line Wrap");
        miToggleWhitespace = new JMenuItem("Toggle Whitespace Visibility"); 
        mi14 = new JMenuItem("Compile and Run");
        
        // Set accelerators
        mi1.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_N, InputEvent.CTRL_DOWN_MASK));
        mi2.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_O, InputEvent.CTRL_DOWN_MASK));
        mi3.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_S, InputEvent.CTRL_DOWN_MASK));
        mi6.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_Q, InputEvent.CTRL_DOWN_MASK));
        mi7.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_Z, InputEvent.CTRL_DOWN_MASK));
        mi8.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_X, InputEvent.CTRL_DOWN_MASK));
        mi9.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_C, InputEvent.CTRL_DOWN_MASK));
        mi10.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_V, InputEvent.CTRL_DOWN_MASK));
        mi11.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_F, InputEvent.CTRL_DOWN_MASK));
        mi12.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_H, InputEvent.CTRL_DOWN_MASK));
        miGoToLine.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_G, InputEvent.CTRL_DOWN_MASK));
        miToggleComment.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_SLASH, InputEvent.CTRL_DOWN_MASK));
        mi14.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_R, InputEvent.CTRL_DOWN_MASK));
        
        // Add action listeners
        JMenuItem[] items = {mi1, miOpenFolder, mi2, mi3, mi4, mi5, mi6, mi7, mi8, mi9, mi10, mi11, mi12, miGoToLine, miToggleComment, mi13, miToggleLineWrap, miToggleWhitespace, mi14};
        for (JMenuItem item : items) {
            item.addActionListener(this);
        }
        
        // Build File menu
        m1.add(mi1);
        m1.add(miOpenFolder);
        m1.add(mi2);
        m1.add(mi3);
        m1.add(mi4);
        m1.addSeparator();
        m1.add(mi5);
        m1.addSeparator();
        m1.add(mi6);
        
        // Build Edit menu
        m2.add(mi7);
        m2.addSeparator();
        m2.add(mi8);
        m2.add(mi9);
        m2.add(mi10);
        m2.addSeparator();
        m2.add(mi11);
        m2.add(mi12);
        m2.addSeparator();
        m2.add(miGoToLine);
        m2.add(miToggleComment);
        
        // Build View menu
        m3.add(mi13);
        m3.addSeparator();
        m3.add(miToggleLineWrap);
        m3.add(miToggleWhitespace);
        
        // Build Run menu
        m4.add(mi14);
        
        // Add menus to menu bar
        mb.add(m1);
        mb.add(m2);
        mb.add(m3);
        mb.add(m4);
        
        f.setJMenuBar(mb);
    }

    // --- File Tree Methods ---
    private void createFileTree() {
        File rootDir = new File(".");
        DefaultMutableTreeNode rootNode = new DefaultMutableTreeNode(rootDir);
        treeModel = new DefaultTreeModel(rootNode);
        
        fileTree = new JTree(treeModel);
        fileTree.setShowsRootHandles(true);
        fileTree.setCellRenderer(new FileTreeCellRenderer());
        
        createChildren(rootNode);
        
        fileTree.addTreeSelectionListener(e -> {
            DefaultMutableTreeNode node = (DefaultMutableTreeNode) fileTree.getLastSelectedPathComponent();
            if (node != null && node.getUserObject() instanceof File) {
                File f = (File) node.getUserObject();
                if (f.isFile()) {
                    SwingUtilities.invokeLater(() -> openFileInNewTab(f));
                }
            }
        });
        
        fileTree.addTreeWillExpandListener(new TreeWillExpandListener() {
            @Override
            public void treeWillExpand(TreeExpansionEvent event) throws ExpandVetoException {
                TreePath p = event.getPath();
                DefaultMutableTreeNode n = (DefaultMutableTreeNode) p.getLastPathComponent();
                if (n.getChildCount() == 1 && n.getFirstChild() instanceof DefaultMutableTreeNode) {
                    DefaultMutableTreeNode c = (DefaultMutableTreeNode) n.getFirstChild();
                    if ("Loading...".equals(c.getUserObject())) {
                        n.removeAllChildren();
                        createChildren(n);
                        treeModel.nodeStructureChanged(n);
                    }
                }
            }
            
            @Override
            public void treeWillCollapse(TreeExpansionEvent event) {}
        });
    }

    private void createChildren(DefaultMutableTreeNode parentNode) {
        if (!(parentNode.getUserObject() instanceof File)) return;
        
        File pf = (File) parentNode.getUserObject();
        if (!pf.isDirectory()) return;
        
        File[] files = pf.listFiles();
        if (files == null) {
            System.err.println("Error listing: " + pf.getAbsolutePath());
            parentNode.add(new DefaultMutableTreeNode("Access Denied"));
            return;
        }
        
        Arrays.sort(files, (f1, f2) -> {
            if (f1.isDirectory() != f2.isDirectory()) {
                return f1.isDirectory() ? -1 : 1;
            }
            return f1.getName().compareToIgnoreCase(f2.getName());
        });
        
        if (files.length == 0) return;
        
        for (File file : files) {
            DefaultMutableTreeNode cn = new DefaultMutableTreeNode(file);
            parentNode.add(cn);
            if (file.isDirectory()) {
                cn.add(new DefaultMutableTreeNode("Loading..."));
            }
        }
    }

    private void updateFileTreeRoot(File newRootDir) {
        if (newRootDir == null || !newRootDir.isDirectory()) {
            showErrorDialog("Open Folder Error", "Invalid directory.");
            return;
        }
        
        DefaultMutableTreeNode newRootNode = new DefaultMutableTreeNode(newRootDir);
        treeModel.setRoot(newRootNode);
        createChildren(newRootNode);
        System.out.println("Tree root updated: " + newRootDir.getAbsolutePath());
    }

    private static class FileTreeCellRenderer extends DefaultTreeCellRenderer {
        @Override
        public Component getTreeCellRendererComponent(JTree t, Object v, boolean s, boolean e, boolean l, int r, boolean f) {
            super.getTreeCellRendererComponent(t, v, s, e, l, r, f);
            if (v instanceof DefaultMutableTreeNode n) {
                Object uo = n.getUserObject();
                if (uo instanceof File file) {
                    setText(file.getName());
                    setIcon(UIManager.getIcon(file.isDirectory() ? 
                        (e ? "Tree.openIcon" : "Tree.closedIcon") : "Tree.leafIcon"));
                } else if (uo instanceof String txt) {
                    setText(txt);
                    setIcon(null);
                }
            }
            return this;
        }
    }

    // --- Tab Management ---
    void addNewTab(String title) {
        RSyntaxTextArea ta = createTextArea();
        RTextScrollPane sp = new RTextScrollPane(ta);
        sp.setLineNumbersEnabled(true);
        sp.setFoldIndicatorEnabled(true);
        
        tabFiles.put(sp, null);
        tabDirtyState.put(sp, false);
        addTab(title, sp);
        tp.setSelectedComponent(sp);
        updateStatusBar();
    }

    void openFileInNewTab(File file) {
        for (Map.Entry<Component, File> entry : tabFiles.entrySet()) {
            if (file.equals(entry.getValue())) {
                tp.setSelectedComponent(entry.getKey());
                return;
            }
        }
        
        RSyntaxTextArea ta = createTextArea();
        RTextScrollPane sp = new RTextScrollPane(ta);
        sp.setLineNumbersEnabled(true);
        sp.setFoldIndicatorEnabled(true);
        
        try (InputStreamReader reader = new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8)) {
            ta.read(reader, null);
            UndoManager um = undoManagers.get(ta);
            if (um != null) um.discardAllEdits();
            ta.setSyntaxEditingStyle(getSyntaxStyleForFile(file));
            tabFiles.put(sp, file);
            tabDirtyState.put(sp, false);
            addTab(file.getName(), sp);
            tp.setSelectedComponent(sp);
            updateStatusBar();
        } catch (IOException ex) {
            showErrorDialog("Open Error", "Error opening file: " + ex.getMessage());
            undoManagers.remove(ta);
        }
    }

    RSyntaxTextArea createTextArea() {
        RSyntaxTextArea ta = new RSyntaxTextArea();
        ta.setFont(globalFont);
        ta.setCodeFoldingEnabled(true);
        ta.setAntiAliasingEnabled(true);
        ta.setTabsEmulated(true);
        ta.setTabSize(4);
        ta.setMarkOccurrences(true);
        
        ta.addCaretListener(e -> updateStatusBar());
        
        final UndoManager um = new UndoManager();
        ta.getDocument().addUndoableEditListener(new UndoableEditListener() {
            @Override
            public void undoableEditHappened(UndoableEditEvent e) {
                um.addEdit(e.getEdit());
                Component sp = SwingUtilities.getAncestorOfClass(RTextScrollPane.class, ta);
                if (sp != null) {
                    IDE1.this.setTabDirty(sp, true);
                    SwingUtilities.invokeLater(IDE1.this::updateStatusBar);
                }
            }
        });
        
        undoManagers.put(ta, um);
        return ta;
    }

    void addTab(String title, RTextScrollPane sp) {
        tp.addTab(title, sp);
        int index = tp.indexOfComponent(sp);
        RSyntaxTextArea ta = (RSyntaxTextArea) sp.getViewport().getView();
        UndoManager um = undoManagers.remove(ta);
        
        if (um == null) {
            System.err.println("Warn: UndoManager mapping failed.");
            um = new UndoManager();
        }
        undoManagers.put(sp, um);
        setTabComponent(index, title, sp);
    }

    void setTabComponent(int index, String title, Component tabComponent) {
        if (index < 0 || index >= tp.getTabCount()) return;
        
        JPanel pnl = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        pnl.setOpaque(false);
        
        boolean isDirty = tabDirtyState.getOrDefault(tabComponent, false);
        String displayTitle = isDirty ? title + "*" : title;
        
        JLabel lbl = new JLabel(displayTitle);
        lbl.putClientProperty("tabComponent", tabComponent);
        File file = tabFiles.get(tabComponent);
        if (file != null) lbl.setToolTipText(file.getAbsolutePath());
        
        pnl.add(lbl);
        pnl.add(new JLabel("  "));
        
        JButton btn = new JButton("x");
        btn.setMargin(new Insets(0, 1, 0, 1));
        btn.setFont(btn.getFont().deriveFont(9f));
        btn.setFocusable(false);
        btn.setForeground(Color.GRAY);
        btn.setBorderPainted(false);
        btn.setContentAreaFilled(false);
        btn.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseEntered(MouseEvent e) {
                btn.setForeground(Color.RED);
            }
            
            @Override
            public void mouseExited(MouseEvent e) {
                btn.setForeground(Color.GRAY);
            }
        });
        
        btn.addActionListener(e -> closeTab(tabComponent));
        pnl.add(btn);
        tp.setTabComponentAt(index, pnl);
    }

    void closeTab(Component tabComponent) {
        int index = tp.indexOfComponent(tabComponent);
        if (index == -1) return;
        
        if (tabDirtyState.getOrDefault(tabComponent, false)) {
            tp.setSelectedIndex(index);
            String baseTitle = tp.getTitleAt(index);
            int choice = JOptionPane.showConfirmDialog(
                f, 
                "'" + baseTitle + "' has unsaved changes. Save?", 
                "Unsaved Changes", 
                JOptionPane.YES_NO_CANCEL_OPTION, 
                JOptionPane.WARNING_MESSAGE);
                
            if (choice == JOptionPane.YES_OPTION) {
                if (!saveFile(false)) return;
            } else if (choice != JOptionPane.NO_OPTION) {
                return;
            }
        }
        
        tp.remove(index);
        UndoManager um = undoManagers.remove(tabComponent);
        if (um != null) um.discardAllEdits();
        tabFiles.remove(tabComponent);
        tabDirtyState.remove(tabComponent);
        
        if (tp.getTabCount() == 0) {
            untitledCount = 1;
            addNewTab("Untitled " + untitledCount);
        }
        updateStatusBar();
    }

    void updateTabTitle(Component tabComponent, String title, boolean isDirty) {
        int index = tp.indexOfComponent(tabComponent);
        if (index != -1) {
            tp.setTitleAt(index, title);
            setTabComponent(index, title, tabComponent);
        }
    }

    void setTabDirty(Component tabComponent, boolean dirty) {
        if (tabComponent != null && 
            tabFiles.containsKey(tabComponent) && 
            tabDirtyState.getOrDefault(tabComponent, false) != dirty) {
            
            tabDirtyState.put(tabComponent, dirty);
            int index = tp.indexOfComponent(tabComponent);
            
            if (index != -1) {
                String baseTitle = tp.getTitleAt(index);
                updateTabTitle(tabComponent, baseTitle, dirty);
                
                if (tabComponent == tp.getSelectedComponent()) {
                    updateStatusBar();
                }
            }
        }
    }

    // --- Status Bar Update ---
    private void updateStatusBar() {
        RSyntaxTextArea currentTextArea = getCurrentTextArea();
        if (currentTextArea != null) {
            try {
                int caretPos = currentTextArea.getCaretPosition();
                int line = currentTextArea.getLineOfOffset(caretPos);
                int col = caretPos - currentTextArea.getLineStartOffset(line);
                Component currentComponent = tp.getSelectedComponent();
                boolean isDirty = (currentComponent != null) && tabDirtyState.getOrDefault(currentComponent, false);
                statusLabel.setText(String.format(" Ln %d, Col %d %s", line + 1, col + 1, (isDirty ? "*" : " ")));
            } catch (BadLocationException e) {
                statusLabel.setText(" ");
            }
        } else {
            statusLabel.setText(" ");
        }
    }

    // --- Utility Methods ---
    RSyntaxTextArea getCurrentTextArea() {
        Component c = tp.getSelectedComponent();
        return getTextAreaForComponent(c);
    }

    RSyntaxTextArea getTextAreaForComponent(Component tabComp) {
        if (tabComp instanceof RTextScrollPane sp) {
            return (RSyntaxTextArea) sp.getViewport().getView();
        } else if (tabComp instanceof JScrollPane jsp) {
            Component v = jsp.getViewport().getView();
            if (v instanceof RSyntaxTextArea r) return r;
        }
        return null;
    }

    File getCurrentFile() {
        Component c = tp.getSelectedComponent();
        return (c != null) ? tabFiles.get(c) : null;
    }

    String getSyntaxStyleForFile(File file) {
        if (file == null) return SyntaxConstants.SYNTAX_STYLE_NONE;
        
        String name = file.getName().toLowerCase();
        if (name.endsWith(".java")) return SyntaxConstants.SYNTAX_STYLE_JAVA;
        if (name.endsWith(".py")) return SyntaxConstants.SYNTAX_STYLE_PYTHON;
        if (name.endsWith(".xml")) return SyntaxConstants.SYNTAX_STYLE_XML;
        if (name.endsWith(".html") || name.endsWith(".htm")) return SyntaxConstants.SYNTAX_STYLE_HTML;
        if (name.endsWith(".css")) return SyntaxConstants.SYNTAX_STYLE_CSS;
        if (name.endsWith(".js")) return SyntaxConstants.SYNTAX_STYLE_JAVASCRIPT;
        if (name.endsWith(".c")) return SyntaxConstants.SYNTAX_STYLE_C;
        if (name.endsWith(".cpp") || name.endsWith(".h") || name.endsWith(".hpp")) return SyntaxConstants.SYNTAX_STYLE_CPLUSPLUS;
        if (name.endsWith(".sql")) return SyntaxConstants.SYNTAX_STYLE_SQL;
        if (name.endsWith(".sh")) return SyntaxConstants.SYNTAX_STYLE_UNIX_SHELL;
        if (name.endsWith(".bat") || name.endsWith(".cmd")) return SyntaxConstants.SYNTAX_STYLE_WINDOWS_BATCH;
        if (name.endsWith(".json")) return SyntaxConstants.SYNTAX_STYLE_JSON;
        if (name.endsWith(".properties")) return SyntaxConstants.SYNTAX_STYLE_PROPERTIES_FILE;
        return SyntaxConstants.SYNTAX_STYLE_NONE;
    }

    // --- Action Handlers ---
    @Override
    public void actionPerformed(ActionEvent e) {
        String cmd = e.getActionCommand();
        RSyntaxTextArea currentTextArea = getCurrentTextArea();
        
        if ("New".equals(cmd)) {
            addNewTab("Untitled " + (++untitledCount));
        }
        else if ("Open Folder...".equals(cmd)) {
            openFolder();
        }
        else if ("Open File...".equals(cmd)) {
            openFile();
        }
        else if ("Save As...".equals(cmd)) {
            saveFile(true);
        }
        else if ("Save".equals(cmd)) {
            saveFile(false);
        }
        else if ("Print".equals(cmd)) {
            if (currentTextArea != null) {
                try {
                    currentTextArea.print();
                } catch (Exception ex) {
                    showErrorDialog("Print Error", "Could not print: " + ex.getMessage());
                    ex.printStackTrace();
                }
            } else {
                showErrorDialog("Print Error", "No active document.");
            }
        }
        else if ("Exit".equals(cmd)) {
            handleExit();
        }
        else if ("Undo".equals(cmd)) {
            Component c = tp.getSelectedComponent();
            if (c != null) {
                UndoManager um = undoManagers.get(c);
                if (um != null && um.canUndo()) {
                    try {
                        um.undo();
                        setTabDirty(c, um.canUndo());
                        updateStatusBar();
                    } catch (CannotUndoException ex) {}
                }
            }
        }
        else if ("Cut".equals(cmd)) {
            if (currentTextArea != null) {
                currentTextArea.cut();
                updateStatusBar();
            }
        }
        else if ("Copy".equals(cmd)) {
            if (currentTextArea != null) currentTextArea.copy();
        }
        else if ("Paste".equals(cmd)) {
            if (currentTextArea != null) {
                currentTextArea.paste();
                updateStatusBar();
            }
        }
        else if ("Find".equals(cmd)) {
            showFindDialog();
        }
        else if ("Replace".equals(cmd)) {
            showReplaceDialog();
        }
        else if ("Go To Line...".equals(cmd)) {
            goToLine();
        }
        else if ("Toggle Comment".equals(cmd)) {
            toggleComment();
        }
        else if ("Font...".equals(cmd)) {
            showFontSettingsDialog();
        }
        else if ("Toggle Line Wrap".equals(cmd)) {
            toggleLineWrap();
        }
        else if ("Toggle Whitespace Visibility".equals(cmd)) {
            toggleWhitespace();
        }
        else if ("Compile and Run".equals(cmd)) {
            Component comp = tp.getSelectedComponent();
            RSyntaxTextArea ta = getTextAreaForComponent(comp);
            File file = getCurrentFile();
            
            if (ta == null || file == null) {
                showErrorDialog("Run Error", "No file selected or saved.");
                return;
            }
            
            if (currentWorker != null && !currentWorker.isDone()) {
                showErrorDialog("Run Error", "Task already running.");
                return;
            }
            
            if (tabDirtyState.getOrDefault(comp, false)) {
                int choice = JOptionPane.showConfirmDialog(
                    f, 
                    "'" + file.getName() + "' is unsaved. Save first?", 
                    "Run", 
                    JOptionPane.YES_NO_CANCEL_OPTION);
                
                if (choice == JOptionPane.YES_OPTION) {
                    if (!saveFile(false)) {
                        showErrorDialog("Run Error", "Save cancelled.");
                        return;
                    }
                } else if (choice != JOptionPane.NO_OPTION) {
                    return;
                }
            }
            
            compileAndRun(file, ta); // Call multi-language version
        }
        else {
            System.err.println("Unhandled action: " + cmd);
        }
    }

    // --- File Operations ---
    void openFile() {
        if (fc == null) fc = new JFileChooser();
        fc.setFileSelectionMode(JFileChooser.FILES_ONLY);
        fc.setDialogTitle("Open File");
        
        Object root = treeModel.getRoot();
        if (root instanceof DefaultMutableTreeNode n && n.getUserObject() instanceof File d) {
            fc.setCurrentDirectory(d);
        } else {
            fc.setCurrentDirectory(new File("."));
        }
        
        int option = fc.showOpenDialog(f);
        if (option == JFileChooser.APPROVE_OPTION) {
            File file = fc.getSelectedFile();
            if (file.isFile()) {
                openFileInNewTab(file);
            } else {
                showErrorDialog("Open Error", "Not a file.");
            }
        }
    }

    void openFolder() {
        if (fc == null) fc = new JFileChooser();
        fc.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        fc.setDialogTitle("Select Project Folder");
        
        Object root = treeModel.getRoot();
        if (root instanceof DefaultMutableTreeNode n && n.getUserObject() instanceof File d) {
            fc.setCurrentDirectory(d);
        } else {
            fc.setCurrentDirectory(new File("."));
        }
        
        int option = fc.showOpenDialog(f);
        if (option == JFileChooser.APPROVE_OPTION) {
            File folder = fc.getSelectedFile();
            updateFileTreeRoot(folder);
        }
    }

    boolean saveFile(boolean saveAs) {
        Component comp = tp.getSelectedComponent();
        if (comp == null) {
            showErrorDialog("Save Error", "No active tab.");
            return false;
        }
        
        RSyntaxTextArea ta = getTextAreaForComponent(comp);
        if (ta == null) return false;
        
        File file = getCurrentFile();
        if (saveAs || file == null) {
            if (fc == null) fc = new JFileChooser();
            
            if (file != null) {
                fc.setSelectedFile(file);
            } else {
                int idx = tp.indexOfComponent(comp);
                String title = (idx != -1) ? tp.getTitleAt(idx) : "Untitled";
                title = title.replace("*", "");
                String ext = ".txt";
                String style = ta.getSyntaxEditingStyle();
                
                if (SyntaxConstants.SYNTAX_STYLE_JAVA.equals(style)) ext = ".java";
                else if (SyntaxConstants.SYNTAX_STYLE_PYTHON.equals(style)) ext = ".py";
                /* ... more extensions could be added here ... */
                
                if (!title.contains(".")) {
                    fc.setSelectedFile(new File(title + ext));
                } else {
                    fc.setSelectedFile(new File(title));
                }
            }
            
            int option = fc.showSaveDialog(f);
            if (option != JFileChooser.APPROVE_OPTION) return false;
            
            File selFile = fc.getSelectedFile();
            if (selFile.exists()) {
                int choice = JOptionPane.showConfirmDialog(
                    f, 
                    "'" + selFile.getName() + "' exists. Overwrite?", 
                    "Overwrite", 
                    JOptionPane.YES_NO_OPTION);
                
                if (choice != JOptionPane.YES_OPTION) return false;
            }
            
            file = selFile;
            
            // Check if file is already open in another tab
            for (Map.Entry<Component, File> entry : tabFiles.entrySet()) {
                if (entry.getKey() != comp && file.equals(entry.getValue())) {
                    showErrorDialog("Save Error", "File open in another tab.");
                    return false;
                }
            }
            
            tabFiles.put(comp, file);
            ta.setSyntaxEditingStyle(getSyntaxStyleForFile(file));
            updateTabTitle(comp, file.getName(), true);
        }
        
        try (Writer writer = new OutputStreamWriter(new FileOutputStream(file), StandardCharsets.UTF_8)) {
            ta.write(writer);
            setTabDirty(comp, false);
            updateTabTitle(comp, file.getName(), false);
            console.append("Saved: " + file.getAbsolutePath() + "\n");
            updateStatusBar();
            return true;
        } catch (IOException ex) {
            showErrorDialog("Save Error", "Could not save: " + ex.getMessage());
            ex.printStackTrace();
            return false;
        }
    }

    // --- Font Settings ---
    void showFontSettingsDialog() {
        FontChooserDialog d = new FontChooserDialog(f, globalFont);
        d.setVisible(true);
        Font newFont = d.getSelectedFont();
        
        if (newFont != null) {
            globalFont = newFont;
            for (int i = 0; i < tp.getTabCount(); i++) {
                RSyntaxTextArea ta = getTextAreaForComponent(tp.getComponentAt(i));
                if (ta != null) ta.setFont(globalFont);
            }
        }
    }

    // --- Manual Find/Replace Methods ---
    void showFindDialog() {
        RSyntaxTextArea ta = getCurrentTextArea();
        if (ta == null) {
            showErrorDialog("Find Error", "No active editor.");
            return;
        }
        
        String s = JOptionPane.showInputDialog(f, "Find:", "Find", JOptionPane.QUESTION_MESSAGE);
        if (s != null && !s.isEmpty()) {
            SearchContext c = new SearchContext(s);
            c.setMatchCase(false);
            c.setRegularExpression(false);
            c.setSearchForward(true);
            c.setWholeWord(false);
            
            boolean found = SearchEngine.find(ta, c).wasFound();
            if (!found) {
                int caret = ta.getCaretPosition();
                ta.setCaretPosition(0);
                found = SearchEngine.find(ta, c).wasFound();
                
                if (!found) {
                    ta.setCaretPosition(caret);
                    JOptionPane.showMessageDialog(f, "Text not found.");
                }
            }
            updateStatusBar();
        }
    }

    void showReplaceDialog() {
        RSyntaxTextArea ta = getCurrentTextArea();
        if (ta == null) {
            showErrorDialog("Replace Error", "No active editor.");
            return;
        }
        
        JTextField ff = new JTextField(20);
        JTextField rf = new JTextField(20);
        JPanel p = new JPanel(new GridBagLayout());
        GridBagConstraints gbc = new GridBagConstraints();
        
        gbc.gridx = 0;
        gbc.gridy = 0;
        gbc.anchor = GridBagConstraints.WEST;
        gbc.insets = new Insets(2, 2, 2, 2);
        p.add(new JLabel("Find:"), gbc);
        
        gbc.gridx = 1;
        gbc.fill = GridBagConstraints.HORIZONTAL;
        gbc.weightx = 1.0;
        p.add(ff, gbc);
        
        gbc.gridx = 0;
        gbc.gridy = 1;
        gbc.fill = GridBagConstraints.NONE;
        gbc.weightx = 0.0;
        p.add(new JLabel("Replace with:"), gbc);
        
        gbc.gridx = 1;
        gbc.fill = GridBagConstraints.HORIZONTAL;
        gbc.weightx = 1.0;
        p.add(rf, gbc);
        
        String sel = ta.getSelectedText();
        if (sel != null && !sel.isEmpty()) {
            ff.setText(sel);
            rf.requestFocusInWindow();
        } else {
            ff.requestFocusInWindow();
        }
        
        int res = JOptionPane.showConfirmDialog(
            f, 
            p, 
            "Replace All", 
            JOptionPane.OK_CANCEL_OPTION, 
            JOptionPane.PLAIN_MESSAGE);
            
        if (res == JOptionPane.OK_OPTION) {
            String s = ff.getText();
            String r = rf.getText();
            
            if (s != null && !s.isEmpty()) {
                SearchContext c = new SearchContext(s);
                c.setReplaceWith(r != null ? r : "");
                c.setMatchCase(false);
                c.setRegularExpression(false);
                c.setWholeWord(false);
                
                int count = SearchEngine.replaceAll(ta, c).getCount();
                if (count > 0) {
                    setTabDirty(tp.getSelectedComponent(), true);
                }
                JOptionPane.showMessageDialog(f, count + " replacements.");
                updateStatusBar();
            } else {
                showErrorDialog("Replace Error", "Find text empty.");
            }
        }
    }

    // --- Editor Actions ---
    private void goToLine() {
        RSyntaxTextArea ta = getCurrentTextArea();
        if (ta == null) return;
        
        String ln = JOptionPane.showInputDialog(f, "Go to Line:", "Go To", JOptionPane.QUESTION_MESSAGE);
        if (ln != null) {
            try {
                int line = Integer.parseInt(ln.trim());
                if (line > 0 && line <= ta.getLineCount()) {
                    ta.setCaretPosition(ta.getLineStartOffset(line - 1));
                    updateStatusBar();
                } else {
                    showErrorDialog("Go To Error", "Line out of range (1-" + ta.getLineCount() + ").");
                }
            } catch (Exception ex) {
                showErrorDialog("Go To Error", "Invalid input.");
            }
        }
    }

    private void toggleComment() {
        RSyntaxTextArea ta = getCurrentTextArea();
        if (ta == null) return;
        
        ActionMap am = ta.getActionMap();
        if (am == null) {
            System.err.println("Err: No ActionMap.");
            return;
        }
        
        Action action = am.get(RSyntaxTextAreaEditorKit.rstaToggleCommentAction);
        if (action != null) {
            action.actionPerformed(new ActionEvent(ta, ActionEvent.ACTION_PERFORMED, null));
            updateStatusBar();
        } else {
            System.err.println("Err: Toggle Comment action missing.");
            showErrorDialog("Error", "Cannot toggle comment.");
        }
    }

    private void toggleLineWrap() {
        RSyntaxTextArea ta = getCurrentTextArea();
        if (ta != null) ta.setLineWrap(!ta.getLineWrap());
    }

    private void toggleWhitespace() {
        RSyntaxTextArea ta = getCurrentTextArea();
        if (ta != null) ta.setWhitespaceVisible(!ta.isWhitespaceVisible());
    }

    // --- Stop Process ---
    private void stopCurrentProcess() {
        if (currentWorker != null && !currentWorker.isDone()) {
            console.append("\n--- Sending termination signal ---\n");
            currentWorker.stopProcess();
        } else {
            console.append("\n--- No process running ---\n");
        }
    }

    private void updateStopButtonState() {
        if (stopProcessButton != null) {
            stopProcessButton.setEnabled(currentWorker != null && !currentWorker.isDone());
        }
    }

    // --- Compile and Run (Handles Language Lookup) ---
    void compileAndRun(File file, RSyntaxTextArea targetTextArea) {
        // --- Determine language from extension ---
        String fileName = file.getName();
        int dotIndex = fileName.lastIndexOf('.');
        if (dotIndex < 1) {
            showErrorDialog("Run Error", "Cannot determine file type.");
            return;
        }
        
        String extension = fileName.substring(dotIndex).toLowerCase();
        LanguageConfig config = languageConfigs.get(extension); // Look up config
        
        if (config == null) {
            showErrorDialog("Run Error", "Language for extension '" + extension + "' not supported.");
            return;
        }
        // --- End language lookup ---

        console.setText("--- Starting task: " + file.getName() + " (" + extension + ") ---\n");
        currentWorker = new CompileRunWorker(file, console, targetTextArea, config); // Pass config

        // Add listener to update button state and clear worker reference when done
        currentWorker.addPropertyChangeListener(evt -> {
            if ("state".equals(evt.getPropertyName()) && SwingWorker.StateValue.DONE.equals(evt.getNewValue())) {
                currentWorker = null; // Clear reference
                SwingUtilities.invokeLater(this::updateStopButtonState); // Update UI on EDT
            }
        });

        updateStopButtonState(); // Enable stop button
        currentWorker.execute(); // Start background task
    }

    // --- CompileRunWorker (Handles Multiple Languages) ---
    class CompileRunWorker extends SwingWorker<Void, String> {
        private File fileToRun;
        private JTextArea consoleOutput;
        private RSyntaxTextArea sourceTextArea;
        private LanguageConfig config;
        private Process runningProcess;
        private static final Pattern commandSplitPattern = Pattern.compile("([^\"]\\S*|\".+?\")\\s*"); // Regex for splitting commands

        CompileRunWorker(File file, JTextArea console, RSyntaxTextArea textArea, LanguageConfig config) {
            this.fileToRun = file;
            this.consoleOutput = console;
            this.sourceTextArea = textArea;
            this.config = config;
        }

        private String formatCommand(String pattern, String sourcePath, String outputFilePath, String dirPath, String baseName) {
            if (pattern == null) return null;
            return pattern.replace("%source%", sourcePath)
                         .replace("%output%", outputFilePath != null ? outputFilePath : "")
                         .replace("%dir%", dirPath)
                         .replace("%basename%", baseName);
        }

        private List<String> splitCommand(String command) {
            List<String> parts = new ArrayList<>();
            Matcher m = commandSplitPattern.matcher(command);
            while (m.find()) {
                parts.add(m.group(1).replace("\"", ""));
            }
            return parts;
        }

        private Thread startStreamReader(InputStream inputStream, String prefix) {
            Thread t = new Thread(() -> {
                try (BufferedReader r = new BufferedReader(new InputStreamReader(inputStream, StandardCharsets.UTF_8))) {
                    String l;
                    while ((l = r.readLine()) != null) {
                        publish(prefix + l);
                    }
                } catch (IOException e) {
                    if (!this.isCancelled() && runningProcess != null && runningProcess.isAlive()) {
                        publish("--- Stream Read Error (" + prefix.trim() + ") ---");
                    }
                }
            }, "StreamReader-" + prefix.trim());
            
            t.setDaemon(true);
            t.start();
            return t;
        }

        @Override
        protected Void doInBackground() throws Exception {
            String sourcePath = fileToRun.getAbsolutePath();
            String dirPath = fileToRun.getParent() != null ? fileToRun.getParent() : ".";
            String baseName = fileToRun.getName();
            int dotIdx = baseName.lastIndexOf('.');
            if (dotIdx > 0) baseName = baseName.substring(0, dotIdx);
            
            String outputFilePath = null;

            if (config.needsCompilation()) {
                publish("Compiling " + fileToRun.getName() + "...");
                outputFilePath = new File(dirPath, baseName + config.outputExtension()).getAbsolutePath();
                String compileCmd = formatCommand(config.compileCommandPattern(), sourcePath, outputFilePath, dirPath, baseName);
                
                if (compileCmd == null) {
                    publish("ERR: Compile command missing.");
                    return null;
                }
                
                publish("CMD: " + compileCmd);
                ProcessBuilder pb = new ProcessBuilder(splitCommand(compileCmd));
                pb.redirectErrorStream(true);
                Process p = pb.start();
                
                try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                    String l;
                    while ((l = r.readLine()) != null) {
                        if (l.toLowerCase().contains("error:")) {
                            publish("ERROR: " + l);
                        } else if (l.toLowerCase().contains("warning:")) {
                            publish("WARN: " + l);
                        } else {
                            publish("CMPLR: " + l);
                        }
                    }
                }
                
                int exitCode = p.waitFor();
                if (exitCode != 0) {
                    publish("--- Compile Failed (Code: " + exitCode + ") ---");
                    return null;
                }
                publish("--- Compile OK ---");
            } else {
                if (config.runCommandPattern().contains("%output%")) {
                    outputFilePath = sourcePath;
                }
                publish("--- Skip Compile ---");
            }
            
            if (isCancelled()) return null;
            
            String runCmd = formatCommand(config.runCommandPattern(), sourcePath, outputFilePath, dirPath, baseName);
            if (runCmd == null) {
                publish("ERR: Run command missing.");
                return null;
            }
            
            publish("Running...");
            publish("CMD: " + runCmd);
            publish("--- Output ---");
            
            ProcessBuilder pb = new ProcessBuilder(splitCommand(runCmd));
            runningProcess = pb.start();
            
            Thread out = startStreamReader(runningProcess.getInputStream(), "");
            Thread err = startStreamReader(runningProcess.getErrorStream(), "ERR: ");
            
            int exitCode = -1;
            try {
                exitCode = runningProcess.waitFor();
                out.join(500);
                err.join(500);
            } catch (InterruptedException e) {
                publish("\n--- Interrupted ---");
                Thread.currentThread().interrupt();
                stopProcess();
            }
            
            if (!isCancelled()) {
                publish("--- Finished (Code: " + exitCode + ") ---");
            }
            
            runningProcess = null;
            return null;
        }

        @Override
        protected void process(List<String> chunks) {
            for (String line : chunks) {
                consoleOutput.append(line + "\n");
                String ext = "";
                int dotIdx = fileToRun.getName().lastIndexOf('.');
                if (dotIdx > 0) ext = fileToRun.getName().substring(dotIdx).toLowerCase();
                
                if (".java".equals(ext) && line.startsWith("ERROR: ")) {
                    highlightErrorLine(line.substring(7), sourceTextArea, fileToRun);
                }
            }
            consoleOutput.setCaretPosition(consoleOutput.getDocument().getLength());
        }

        @Override
        protected void done() {
            runningProcess = null;
            try {
                if (!isCancelled()) get();
            } catch (Exception e) {
                if (!(e instanceof java.util.concurrent.CancellationException)) {
                    publish("\n--- Task Exception ---");
                    StringWriter sw = new StringWriter();
                    e.printStackTrace(new PrintWriter(sw));
                    publish(sw.toString());
                    consoleOutput.setCaretPosition(consoleOutput.getDocument().getLength());
                } else {
                    publish("\n--- Task Cancelled ---");
                }
            }
        }

        public void stopProcess() {
            if (runningProcess != null && runningProcess.isAlive()) {
                publish("\n--- Terminating Process ---");
                runningProcess.destroy();
                try {
                    if (!runningProcess.waitFor(500, TimeUnit.MILLISECONDS)) {
                        publish("--- Forcing Termination ---");
                        runningProcess.destroyForcibly();
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    publish("--- Interrupt Force Kill ---");
                    runningProcess.destroyForcibly();
                }
                this.cancel(true);
            }
            runningProcess = null;
        }
    }

    // --- Error Handling and Highlighting ---
    void highlightErrorLine(String errorLine, RSyntaxTextArea targetTextArea, File sourceFile) {
        if (targetTextArea == null || sourceFile == null) return;
        
        String fn = sourceFile.getName();
        int fcIdx = errorLine.indexOf(fn + ":");
        if (fcIdx != -1) {
            String after = errorLine.substring(fcIdx + fn.length() + 1);
            int lnIdx = after.indexOf(":");
            if (lnIdx != -1) {
                String lnStr = after.substring(0, lnIdx).trim();
                try {
                    int lineNum = Integer.parseInt(lnStr);
                    if (lineNum > 0 && lineNum <= targetTextArea.getLineCount()) {
                        final int line = lineNum - 1;
                        SwingUtilities.invokeLater(() -> {
                            try {
                                targetTextArea.setCaretPosition(targetTextArea.getLineStartOffset(line));
                                targetTextArea.requestFocusInWindow();
                            } catch (Exception ex) {
                                System.err.println("Highlight Err: " + ex.getMessage());
                            }
                        });
                    }
                } catch (NumberFormatException ex) {}
            }
        }
    }

    void showErrorDialog(String title, String message) {
        JOptionPane.showMessageDialog(f, message, title, JOptionPane.ERROR_MESSAGE);
    }

    // --- Application Exit ---
    void handleExit() {
        boolean dirty = false;
        List<Component> dirtyList = new ArrayList<>();
        
        for (int i = 0; i < tp.getTabCount(); i++) {
            Component c = tp.getComponentAt(i);
            if (tabDirtyState.getOrDefault(c, false)) {
                dirty = true;
                dirtyList.add(c);
            }
        }
        
        if (!dirty) {
            f.dispose();
            System.exit(0);
            return;
        }
        
        int choice = JOptionPane.showConfirmDialog(
            f, 
            "Save changes before exiting?", 
            "Unsaved Changes", 
            JOptionPane.YES_NO_CANCEL_OPTION);
            
        if (choice == JOptionPane.CANCEL_OPTION || choice == JOptionPane.CLOSED_OPTION) {
            return;
        }
        
        if (choice == JOptionPane.YES_OPTION) {
            boolean allSaved = true;
            for (Component c : dirtyList) {
                tp.setSelectedComponent(c);
                if (!saveFile(false)) {
                    allSaved = false;
                    int cont = JOptionPane.showConfirmDialog(
                        f, 
                        "Failed to save '" + tp.getTitleAt(tp.getSelectedIndex()) + "'. Continue closing?", 
                        "Save Failed", 
                        JOptionPane.YES_NO_OPTION);
                        
                    if (cont != JOptionPane.YES_OPTION) {
                        return;
                    }
                }
            }
            
            if (allSaved || 
                JOptionPane.showConfirmDialog(
                    f, 
                    "Failed saves occurred. Exit anyway?", 
                    "Confirm Exit", 
                    JOptionPane.YES_NO_OPTION) == JOptionPane.YES_OPTION) {
                
                f.dispose();
                System.exit(0);
            }
        } else {
            f.dispose();
            System.exit(0);
        }
    }

    // --- Main Method ---
    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            try {
                UIManager.setLookAndFeel(new FlatLightLaf());
            } catch (Exception ex) {
                System.err.println("LaF Error: " + ex.getMessage());
            }
            new IDE1();
        });
    }
} // === End of IDE1 class ===

// === Helper Font Chooser Dialog (Separate Class) ===
class FontChooserDialog extends JDialog {
    private JComboBox<String> fontComboBox;
    private JComboBox<Object> sizeComboBox;
    private Font selectedFont;

    public FontChooserDialog(Frame parent, Font currentFont) {
        super(parent, "Choose Font", true);
        setLayout(new BorderLayout());
        setResizable(false);
        
        GraphicsEnvironment ge = GraphicsEnvironment.getLocalGraphicsEnvironment();
        fontComboBox = new JComboBox<>(ge.getAvailableFontFamilyNames());
        fontComboBox.setSelectedItem(currentFont.getFamily());
        
        Integer[] sizes = {8, 9, 10, 11, 12, 13, 14, 16, 18, 20, 22, 24, 28, 32, 36, 48, 72};
        sizeComboBox = new JComboBox<>(sizes);
        sizeComboBox.setSelectedItem(currentFont.getSize());
        sizeComboBox.setEditable(true);
        
        JLabel previewLabel = new JLabel("AaBbYyZz 123");
        previewLabel.setHorizontalAlignment(SwingConstants.CENTER);
        previewLabel.setFont(currentFont);
        
        ActionListener previewUpdater = e -> {
            try {
                String f = (String) fontComboBox.getSelectedItem();
                Object s = sizeComboBox.getSelectedItem();
                if (f != null && s != null) {
                    int size = Integer.parseInt(s.toString());
                    if (size > 0) {
                        previewLabel.setFont(new Font(f, Font.PLAIN, size));
                    }
                }
            } catch (Exception ex) {}
        };
        
        fontComboBox.addActionListener(previewUpdater);
        sizeComboBox.addActionListener(previewUpdater);
        
        JPanel panel = new JPanel(new GridBagLayout());
        GridBagConstraints gbc = new GridBagConstraints();
        gbc.insets = new Insets(5, 5, 5, 5);
        gbc.anchor = GridBagConstraints.WEST;
        
        gbc.gridx = 0;
        gbc.gridy = 0;
        panel.add(new JLabel("Font:"), gbc);
        
        gbc.gridx = 1;
        gbc.fill = GridBagConstraints.HORIZONTAL;
        gbc.weightx = 1.0;
        panel.add(fontComboBox, gbc);
        
        gbc.gridx = 0;
        gbc.gridy = 1;
        gbc.fill = GridBagConstraints.NONE;
        gbc.weightx = 0.0;
        panel.add(new JLabel("Size:"), gbc);
        
        gbc.gridx = 1;
        gbc.fill = GridBagConstraints.HORIZONTAL;
        gbc.weightx = 1.0;
        panel.add(sizeComboBox, gbc);
        
        gbc.gridx = 0;
        gbc.gridy = 2;
        gbc.gridwidth = 2;
        gbc.fill = GridBagConstraints.HORIZONTAL;
        gbc.insets = new Insets(10, 0, 10, 0);
        panel.add(new JSeparator(), gbc);
        
        gbc.gridx = 0;
        gbc.gridy = 3;
        gbc.gridwidth = 2;
        gbc.fill = GridBagConstraints.HORIZONTAL;
        gbc.insets = new Insets(5, 5, 10, 5);
        panel.add(previewLabel, gbc);
        
        JButton okButton = new JButton("OK");
        JButton cancelButton = new JButton("Cancel");
        
        okButton.addActionListener(e -> {
            try {
                String f = (String) fontComboBox.getSelectedItem();
                int s = Integer.parseInt(sizeComboBox.getSelectedItem().toString());
                if (f != null && s > 0) {
                    selectedFont = new Font(f, Font.PLAIN, s);
                } else {
                    selectedFont = null;
                }
            } catch (Exception ex) {
                JOptionPane.showMessageDialog(
                    this, 
                    "Invalid font selection.", 
                    "Error", 
                    JOptionPane.ERROR_MESSAGE);
                selectedFont = null;
                return;
            }
            setVisible(false);
        });
        
        cancelButton.addActionListener(e -> {
            selectedFont = null;
            setVisible(false);
        });
        
        JPanel buttonPanel = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        buttonPanel.add(okButton);
        buttonPanel.add(cancelButton);
        
        add(panel, BorderLayout.CENTER);
        add(buttonPanel, BorderLayout.SOUTH);
        
        pack();
        setMinimumSize(new Dimension(350, 220));
        setLocationRelativeTo(parent);
    }

    public Font getSelectedFont() {
        return selectedFont;
    }
} // === End of FontChooserDialog class ===