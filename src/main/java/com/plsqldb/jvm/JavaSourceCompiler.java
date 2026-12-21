package com.plsqldb.jvm;

import com.plsqldb.common.DatabaseException;

import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.ToolProvider;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class JavaSourceCompiler {

    public Map<String, byte[]> compile(String sourceName, String sourceCode) {
        if (sourceCode == null || sourceCode.isBlank()) {
            throw DatabaseException.valueError("Java source cannot be empty");
        }
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) {
            throw DatabaseException.internal("JavaCompiler is not available. Use a JDK (not a JRE) to run PLSQLDB.");
        }

        String className = inferPrimaryClassName(sourceCode, sourceName);
        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
        var standardFileManager = compiler.getStandardFileManager(diagnostics, Locale.ROOT, StandardCharsets.UTF_8);
        MemoryJavaFileManager fileManager = new MemoryJavaFileManager(standardFileManager);

        List<JavaFileObject> sources = List.of(new InMemorySourceFile(className, sourceCode));
        List<String> options = new ArrayList<>();
        options.add("-encoding");
        options.add("UTF-8");

        Boolean ok = compiler.getTask(null, fileManager, diagnostics, options, null, sources).call();
        try {
            fileManager.close();
            standardFileManager.close();
        } catch (Exception ignored) {
            // best effort
        }

        if (!Boolean.TRUE.equals(ok)) {
            StringBuilder sb = new StringBuilder("Java source compilation failed for ").append(sourceName).append(":");
            for (Diagnostic<? extends JavaFileObject> d : diagnostics.getDiagnostics()) {
                if (d.getKind() == Diagnostic.Kind.ERROR) {
                    sb.append("\n").append(d.getLineNumber()).append(":").append(d.getColumnNumber())
                            .append(" ").append(d.getMessage(Locale.ROOT));
                }
            }
            throw DatabaseException.valueError(sb.toString());
        }

        Map<String, byte[]> compiled = fileManager.getCompiledClassBytes();
        if (compiled.isEmpty()) {
            throw DatabaseException.internal("Java compilation produced no class files for " + sourceName);
        }
        return compiled;
    }

    private String inferPrimaryClassName(String sourceCode, String sourceName) {
        // Try package + public class/name
        String packageName = null;
        Matcher pkg = Pattern.compile("(?m)\\bpackage\\s+([a-zA-Z_][\\w\\.]*)\\s*;").matcher(sourceCode);
        if (pkg.find()) {
            packageName = pkg.group(1);
        }

        Matcher cls = Pattern.compile("(?m)\\bpublic\\s+(?:class|enum|record|interface)\\s+([A-Za-z_][\\w]*)\\b").matcher(sourceCode);
        String simple = null;
        if (cls.find()) {
            simple = cls.group(1);
        } else {
            Matcher any = Pattern.compile("(?m)\\b(?:class|enum|record|interface)\\s+([A-Za-z_][\\w]*)\\b").matcher(sourceCode);
            if (any.find()) {
                simple = any.group(1);
            }
        }

        if (simple == null) {
            // fallback to sourceName (strip quotes/extension-like)
            simple = sanitizeSimpleName(sourceName);
        }

        return packageName == null || packageName.isBlank() ? simple : packageName + "." + simple;
    }

    private String sanitizeSimpleName(String sourceName) {
        String s = sourceName == null ? "GeneratedJavaSource" : sourceName.trim();
        if (s.isEmpty()) s = "GeneratedJavaSource";
        // if fully qualified, keep last simple for file object but return as-is when looks valid
        if (s.matches("[a-zA-Z_][\\w]*(\\.[a-zA-Z_][\\w]*)*")) {
            return s;
        }
        // take last segment and remove invalid chars
        String simple = s;
        int dot = simple.lastIndexOf('.');
        if (dot >= 0 && dot < simple.length() - 1) {
            simple = simple.substring(dot + 1);
        }
        simple = simple.replaceAll("[^A-Za-z0-9_]", "");
        if (simple.isEmpty()) simple = "GeneratedJavaSource";
        if (!Character.isJavaIdentifierStart(simple.charAt(0))) {
            simple = "J" + simple;
        }
        return simple;
    }
}
