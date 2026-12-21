package com.plsqldb.cli;

import com.plsqldb.ast.Statement;
import com.plsqldb.common.DatabaseException;
import com.plsqldb.common.Value;
import com.plsqldb.engine.DatabaseEngine;
import com.plsqldb.engine.QueryResult;
import com.plsqldb.parser.Parser;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JMenu;
import javax.swing.JMenuBar;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.text.JTextComponent;
import javax.swing.table.DefaultTableModel;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.event.ActionEvent;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public final class GuiApp {

    private final JFrame frame = new JFrame("PLSQLDB - SQL/PLSQL GUI");
    private final JTextArea editor = new JTextArea();
    private final JTextArea outputArea = new JTextArea();
    private final DefaultTableModel tableModel = new DefaultTableModel();
    private final JTable resultTable = new JTable(tableModel);
    private final JLabel statusLabel = new JLabel("Ready");
    private final JTextField dataDirField = new JTextField(".plsqldb-data", 28);
    private DatabaseEngine engine;

    private static final int DEFAULT_FONT_SIZE = 14;
    private static final int MIN_FONT_SIZE = 8;
    private static final int MAX_FONT_SIZE = 36;
    private int fontSize = DEFAULT_FONT_SIZE;
    private JTextComponent lastFocusedText;

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            try {
                UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
            } catch (Exception ignored) {
                // default look and feel is fine
            }
            GuiApp app = new GuiApp();
            app.init(args);
            app.frame.setVisible(true);
        });
    }

    private void init(String[] args) {
        Path dataDir = args.length > 0 ? Path.of(args[0]) : Path.of(".plsqldb-data");
        dataDirField.setText(dataDir.toString());
        engine = new DatabaseEngine(dataDir);

        frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        frame.setLayout(new BorderLayout());
        frame.setJMenuBar(buildMenuBar());

        JPanel top = new JPanel(new FlowLayout(FlowLayout.LEFT));
        top.add(new JLabel("Data dir:"));
        top.add(dataDirField);
        JButton openDbButton = new JButton("Open/Create DB");
        openDbButton.addActionListener(this::onOpenDb);
        top.add(openDbButton);
        JButton runButton = new JButton("Run Script");
        runButton.addActionListener(e -> runScript());
        top.add(runButton);
        JButton clearOutputButton = new JButton("Clear Output");
        clearOutputButton.addActionListener(e -> outputArea.setText(""));
        top.add(clearOutputButton);
        frame.add(top, BorderLayout.NORTH);

        editor.setTabSize(2);
        trackFocus(editor);
        editor.setText(sampleScript());
        JScrollPane editorScroll = new JScrollPane(editor);
        editorScroll.setBorder(BorderFactory.createTitledBorder("SQL / PL/SQL Script"));

        outputArea.setEditable(false);
        outputArea.setLineWrap(false);
        trackFocus(outputArea);
        JScrollPane outputScroll = new JScrollPane(outputArea);
        outputScroll.setBorder(BorderFactory.createTitledBorder("Messages / DBMS_OUTPUT"));

        resultTable.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        trackFocus(dataDirField);
        applyFontSize(DEFAULT_FONT_SIZE);
        JScrollPane tableScroll = new JScrollPane(resultTable);
        tableScroll.setBorder(BorderFactory.createTitledBorder("Last Query Result"));

        JTabbedPane bottomTabs = new JTabbedPane();
        bottomTabs.addTab("Output", outputScroll);
        bottomTabs.addTab("Result Table", tableScroll);

        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, editorScroll, bottomTabs);
        split.setResizeWeight(0.55);
        split.setDividerLocation(360);
        frame.add(split, BorderLayout.CENTER);

        JPanel statusPanel = new JPanel(new BorderLayout());
        statusPanel.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));
        statusPanel.add(statusLabel, BorderLayout.CENTER);
        frame.add(statusPanel, BorderLayout.SOUTH);

        frame.setPreferredSize(new Dimension(1200, 800));
        frame.pack();
        frame.setLocationRelativeTo(null);

        appendOutput("Connected to data dir: " + engine.storageManager().dbFile().getParent().toAbsolutePath());
        appendOutput("Ready. Press 'Run Script' (Ctrl+Enter).");
        status("Ready");
    }

    private JMenuBar buildMenuBar() {
        JMenuBar bar = new JMenuBar();

        JMenu file = new JMenu("File");
        JMenuItem openScript = new JMenuItem("Open Script...");
        openScript.addActionListener(e -> openScriptFile());
        JMenuItem saveScript = new JMenuItem("Save Script...");
        saveScript.addActionListener(e -> saveScriptFile());
        JMenuItem exit = new JMenuItem("Exit");
        exit.addActionListener(e -> frame.dispose());
        file.add(openScript);
        file.add(saveScript);
        file.addSeparator();
        file.add(exit);

        JMenu run = new JMenu("Run");
        JMenuItem runScript = new JMenuItem("Run Script");
        runScript.setAccelerator(KeyStroke.getKeyStroke("control ENTER"));
        runScript.addActionListener(e -> runScript());
        JMenuItem clear = new JMenuItem("Clear Output");
        clear.addActionListener(e -> outputArea.setText(""));
        run.add(runScript);
        run.add(clear);

        JMenu help = new JMenu("Help");
        JMenuItem about = new JMenuItem("About");
        about.addActionListener(e -> JOptionPane.showMessageDialog(frame,
                "PLSQLDB GUI\n\nA lightweight SQL/PLSQL engine in Java.\nSupports SQL, PL/SQL blocks, and Java stored procedures.\n\nUse ';' for SQL statements and '/' for PL/SQL/CREATE blocks when needed.",
                "About PLSQLDB",
                JOptionPane.INFORMATION_MESSAGE));
        help.add(about);

        bar.add(file);
        bar.add(buildEditMenu());
        bar.add(run);
        bar.add(help);
        return bar;
    }

    private JMenu buildEditMenu() {
        JMenu edit = new JMenu("Edit");

        JMenuItem cut = new JMenuItem("Cut");
        cut.setAccelerator(KeyStroke.getKeyStroke("control X"));
        cut.addActionListener(e -> activeText().cut());
        JMenuItem copy = new JMenuItem("Copy");
        copy.setAccelerator(KeyStroke.getKeyStroke("control C"));
        copy.addActionListener(e -> activeText().copy());
        JMenuItem paste = new JMenuItem("Paste");
        paste.setAccelerator(KeyStroke.getKeyStroke("control V"));
        paste.addActionListener(e -> activeText().paste());
        JMenuItem selectAll = new JMenuItem("Select All");
        selectAll.setAccelerator(KeyStroke.getKeyStroke("control A"));
        selectAll.addActionListener(e -> activeText().selectAll());

        JMenuItem increase = new JMenuItem("Increase Font Size");
        increase.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_EQUALS, InputEvent.CTRL_DOWN_MASK));
        increase.addActionListener(e -> applyFontSize(fontSize + 1));
        JMenuItem decrease = new JMenuItem("Decrease Font Size");
        decrease.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_MINUS, InputEvent.CTRL_DOWN_MASK));
        decrease.addActionListener(e -> applyFontSize(fontSize - 1));
        JMenuItem reset = new JMenuItem("Reset Font Size");
        reset.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_0, InputEvent.CTRL_DOWN_MASK));
        reset.addActionListener(e -> applyFontSize(DEFAULT_FONT_SIZE));

        edit.add(cut);
        edit.add(copy);
        edit.add(paste);
        edit.add(selectAll);
        edit.addSeparator();
        edit.add(increase);
        edit.add(decrease);
        edit.add(reset);
        return edit;
    }

    private void trackFocus(JTextComponent component) {
        component.addFocusListener(new FocusAdapter() {
            @Override
            public void focusGained(FocusEvent e) {
                lastFocusedText = component;
            }
        });
    }

    private JTextComponent activeText() {
        return lastFocusedText == null ? editor : lastFocusedText;
    }

    private void applyFontSize(int size) {
        fontSize = Math.max(MIN_FONT_SIZE, Math.min(MAX_FONT_SIZE, size));
        Font mono = new Font(Font.MONOSPACED, Font.PLAIN, fontSize);
        editor.setFont(mono);
        outputArea.setFont(mono);
        resultTable.setFont(mono);
        resultTable.setRowHeight(fontSize + 6);
        if (resultTable.getTableHeader() != null) {
            resultTable.getTableHeader().setFont(mono);
        }
        status("Font size: " + fontSize);
    }

    private void onOpenDb(ActionEvent e) {
        String path = dataDirField.getText().trim();
        if (path.isEmpty()) {
            JOptionPane.showMessageDialog(frame, "Data directory cannot be empty.", "Error", JOptionPane.ERROR_MESSAGE);
            return;
        }
        try {
            engine = new DatabaseEngine(Path.of(path));
            appendOutput("Opened data dir: " + engine.storageManager().dbFile().getParent().toAbsolutePath());
            status("Database opened");
        } catch (Exception ex) {
            showError(ex);
        }
    }

    private void runScript() {
        String script = editor.getText();
        if (script == null || script.trim().isEmpty()) {
            status("Nothing to run");
            return;
        }
        status("Running...");
        appendOutput("\n--- EXECUTE ---");

        // Run on background thread to keep UI responsive.
        new Thread(() -> {
            List<String> messages = new ArrayList<>();
            QueryResult lastQuery = null;
            try {
                List<Statement> statements = Parser.parseScript(script);
                for (Statement stmt : statements) {
                    QueryResult result = engine.execute(stmt);
                    if (result != null) {
                        if (result.message() != null && result.columns().isEmpty()) {
                            messages.add(result.message());
                        } else if (!result.columns().isEmpty() || result.isQuery()) {
                            lastQuery = result;
                            messages.add("Query returned " + result.rowCount() + " row(s).");
                        } else if (result.updateCount() >= 0) {
                            messages.add(result.message() != null ? result.message() : (result.updateCount() + " row(s) affected"));
                        }
                    }
                    // Drain DBMS_OUTPUT after each statement
                    for (String line : engine.dbmsOutput().drainLines()) {
                        messages.add("DBMS_OUTPUT> " + line);
                    }
                }
            } catch (DatabaseException ex) {
                messages.add("ERROR: " + ex.getMessage());
                for (String line : engine.dbmsOutput().drainLines()) {
                    messages.add("DBMS_OUTPUT> " + line);
                }
            } catch (RuntimeException ex) {
                String msg = ex.getMessage() == null ? ex.toString() : ex.getMessage();
                messages.add("ERROR: " + msg);
            } finally {
                // Each GUI run is an independent session: discard uncommitted work and
                // release any locks held by an unfinished transaction.
                engine.rollbackActiveTransaction();
            }

            QueryResult finalLastQuery = lastQuery;
            List<String> finalMessages = messages;
            SwingUtilities.invokeLater(() -> {
                for (String msg : finalMessages) {
                    appendOutput(msg);
                }
                if (finalLastQuery != null) {
                    showQueryResult(finalLastQuery);
                }
                status("Done");
            });
        }, "plsqldb-executor").start();
    }

    private void showQueryResult(QueryResult result) {
        List<String> columns = result.columns();
        Object[][] data = new Object[result.rows().size()][columns.size()];
        for (int r = 0; r < result.rows().size(); r++) {
            List<Value> row = result.rows().get(r);
            for (int c = 0; c < columns.size(); c++) {
                Value v = c < row.size() ? row.get(c) : Value.nullValue();
                data[r][c] = (v == null || v.isNull()) ? "NULL" : v.display();
            }
        }
        tableModel.setDataVector(data, columns.toArray());
        for (int c = 0; c < resultTable.getColumnModel().getColumnCount(); c++) {
            resultTable.getColumnModel().getColumn(c).setPreferredWidth(140);
        }
    }

    private void openScriptFile() {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("Open SQL/PLSQL Script");
        if (chooser.showOpenDialog(frame) == JFileChooser.APPROVE_OPTION) {
            File file = chooser.getSelectedFile();
            try {
                String content = Files.readString(file.toPath(), StandardCharsets.UTF_8);
                editor.setText(content);
                status("Opened " + file.getName());
            } catch (IOException ex) {
                showError(ex);
            }
        }
    }

    private void saveScriptFile() {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("Save SQL/PLSQL Script");
        if (chooser.showSaveDialog(frame) == JFileChooser.APPROVE_OPTION) {
            File file = chooser.getSelectedFile();
            try {
                Files.writeString(file.toPath(), editor.getText(), StandardCharsets.UTF_8);
                status("Saved " + file.getName());
            } catch (IOException ex) {
                showError(ex);
            }
        }
    }

    private void appendOutput(String text) {
        outputArea.append(text + "\n");
        outputArea.setCaretPosition(outputArea.getDocument().getLength());
    }

    private void status(String text) {
        statusLabel.setText(text);
    }

    private void showError(Exception ex) {
        String msg = ex.getMessage() == null ? ex.toString() : ex.getMessage();
        appendOutput("ERROR: " + msg);
        status("Error");
        JOptionPane.showMessageDialog(frame, msg, "Error", JOptionPane.ERROR_MESSAGE);
    }

    private String sampleScript() {
        return ""
                + "CREATE TABLE employees (id NUMBER, name VARCHAR2(50), salary NUMBER);\n"
                + "INSERT INTO employees (id, name, salary) VALUES (1, 'Alice', 100);\n"
                + "INSERT INTO employees (id, name, salary) VALUES (2, 'Bob', 150);\n"
                + "INSERT INTO employees (id, name, salary) VALUES (3, 'Carol', 120);\n"
                + "\n"
                + "SELECT id, name, salary FROM employees ORDER BY id;\n"
                + "\n"
                + "CREATE OR REPLACE AND COMPILE JAVA SOURCE NAMED \"MathUtil\" AS\n"
                + "'public class MathUtil { public static int add(int a, int b) { return a + b; } }'\n"
                + "/\n"
                + "\n"
                + "CREATE OR REPLACE FUNCTION java_add(a NUMBER, b NUMBER) RETURN NUMBER\n"
                + "AS LANGUAGE JAVA NAME 'MathUtil.add(int, int) return int';\n"
                + "/\n"
                + "\n"
                + "DECLARE\n"
                + "  v_total NUMBER := 0;\n"
                + "  v_name VARCHAR2(50);\n"
                + "  v_salary NUMBER;\n"
                + "  CURSOR c IS SELECT name, salary FROM employees ORDER BY id;\n"
                + "BEGIN\n"
                + "  OPEN c;\n"
                + "  LOOP\n"
                + "    FETCH c INTO v_name, v_salary;\n"
                + "    EXIT WHEN c%NOTFOUND;\n"
                + "    v_total := v_total + v_salary;\n"
                + "    DBMS_OUTPUT.PUT_LINE(v_name || ' => ' || v_salary);\n"
                + "  END LOOP;\n"
                + "  CLOSE c;\n"
                + "  DBMS_OUTPUT.PUT_LINE('TOTAL=' || v_total);\n"
                + "  DBMS_OUTPUT.PUT_LINE('JAVA_ADD=' || java_add(20, 22));\n"
                + "END;\n"
                + "/\n";
    }
}
