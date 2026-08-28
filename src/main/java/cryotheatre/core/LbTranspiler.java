package cryotheatre.core;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;

/**
 * Converts LightBulb (.lb) scripts into real .java source files.
 *
 * Pipeline:
 *   1. Read a .lb file from the resources folder
 *   2. Extract the class name, field declarations, custom methods, init/loop bodies
 *   3. Rewrite #(uuid) references into wardrobe.getId(Actor.Type.X, "uuid") calls
 *   4. Stitch everything into a real Java class and write it into the src folder
 *
 * This does NOT build an AST. It uses LbScanner for brace/comment/string-safe
 * scanning so it doesn't get fooled by nested blocks, comments, or string
 * literals containing lookalike tokens.
 */
public class LbTranspiler {

    // Maps LightBulb field type -> Actor.Type enum constant used by wardrobe.getId(...)
    private static final Map<String, String> TYPE_TO_ENUM = Map.of(
            "Actor", "Actor.Type.ACTOR",
            "Light", "Actor.Type.LIGHT",
            "Camera", "Actor.Type.CAMERA"
    );

    private final String src;
    private final LbScanner scanner;

    public LbTranspiler(String src) {
        this.src = src;
        this.scanner = new LbScanner(src);
    }

    // ---------------------------------------------------------------
    // Public entry point
    // ---------------------------------------------------------------

    /**
     * Reads inputLbPath, transpiles it, and writes the resulting .java
     * file into outputSrcDir using the class name found in the script
     * (e.g. "Main" -> Main.java).
     */
    public static Path transpileFile(Path inputLbPath, Path outputSrcDir) throws IOException {
        String source = Files.readString(inputLbPath);
        LbTranspiler transpiler = new LbTranspiler(source);

        String className = transpiler.findClassName();
        if (className == null) {
            throw new IllegalStateException("Could not find a class block in " + inputLbPath
                    + " (expected something like 'Main { ... }')");
        }

        String javaSource = transpiler.toJava(className);

        Files.createDirectories(outputSrcDir);
        Path outputPath = outputSrcDir.resolve(className + ".java");
        Files.writeString(outputPath, javaSource);

        return outputPath;
    }

    // ---------------------------------------------------------------
    // Core transpile logic
    // ---------------------------------------------------------------

    /**
     * Returns a same-length copy of the input with comment and string
     * contents replaced by spaces (line comments, block comments, and
     * "..." string literals). Indices stay aligned with the original,
     * so this is safe to use purely for pattern-matching scans without
     * needing to remap positions back afterward.
     */
    private static String maskCommentsAndStrings(String s) {
        char[] out = s.toCharArray();
        int i = 0;
        int n = s.length();
        while (i < n) {
            char c = s.charAt(i);
            if (c == '/' && i + 1 < n && s.charAt(i + 1) == '/') {
                int end = s.indexOf('\n', i);
                end = (end == -1) ? n : end;
                for (int k = i; k < end; k++) out[k] = ' ';
                i = end;
                continue;
            }
            if (c == '/' && i + 1 < n && s.charAt(i + 1) == '*') {
                int end = s.indexOf("*/", i + 2);
                end = (end == -1) ? n : end + 2;
                for (int k = i; k < end; k++) out[k] = ' ';
                i = end;
                continue;
            }
            if (c == '"') {
                int j = i + 1;
                while (j < n && s.charAt(j) != '"') {
                    if (s.charAt(j) == '\\') j++;
                    j++;
                }
                j = Math.min(j + 1, n);
                for (int k = i; k < j; k++) out[k] = ' ';
                i = j;
                continue;
            }
            i++;
        }
        return new String(out);
    }

    /**
     * Finds the outer class name, e.g. "Main" in "Main { ... }".
     * Takes the first top-level `Identifier {` in the file.
     *
     * Scans a comment/string-masked copy of the source so a stray word
     * followed by '{' inside a comment or string literal can't be
     * mistaken for the class declaration (e.g. a comment mentioning
     * "braces { like this }" must not match before the real "Main {").
     */
    public String findClassName() {
        String masked = maskCommentsAndStrings(src);
        Matcher m = Pattern.compile("\\b([A-Za-z_][A-Za-z0-9_]*)\\s*\\{").matcher(masked);
        if (m.find()) {
            return m.group(1);
        }
        return null;
    }

    public String toJava(String className) {
        String body = scanner.findBlockBody(className);
        if (body == null) {
            throw new IllegalStateException("Could not extract body of class '" + className + "'");
        }
        if (!body.contains("init")) {
            throw new IllegalStateException("Script is missing a required init { } block");
        }

        LbScanner bodyScanner = new LbScanner(body);

        List<FieldDecl> fields = extractFieldDecls(body);
        String initBody = bodyScanner.findBlockBody("init");
        String loopBody = bodyScanner.findBlockBody("loop"); // may be null, loop is optional
        List<String> customMethods = extractCustomMethods(body, fields);

        StringBuilder out = new StringBuilder();
        out.append("// AUTO-GENERATED by LbTranspiler. Do not edit directly — edit the .lb source instead.\n");
        out.append("package cryotheatre.generated;\n\n");
        out.append("import cryotheatre.core.LightBulbScript;\n");
        out.append("import cryotheatre.audience.Wardrobe;\n");
        out.append("import cryotheatre.audience.Wardrobe.Actor;\n");
        out.append("import cryotheatre.core.Light;\n");
        out.append("import cryotheatre.audience.Lens;\n\n");
        out.append("public class ").append(className).append(" implements LightBulbScript {\n\n");

        // Fields
        for (FieldDecl f : fields) {
            out.append("    ").append(f.type).append(" ").append(f.name)
                    .append(" = ").append(rewriteUuidRefs(f.rawInitializer, f.type)).append(";\n");
        }
        if (!fields.isEmpty()) out.append("\n");

        // Custom methods (already extracted verbatim except uuid rewriting)
        for (String method : customMethods) {
            out.append(indent(method, 1)).append("\n\n");
        }

        // init()
        out.append("    @Override\n    public void init() {\n");
        out.append(indent(rewriteSetScene(rewriteUuidRefs(initBody, null)), 2)).append("\n");
        out.append("    }\n\n");

        // loop() — only emitted if present
        if (loopBody != null) {
            out.append("    @Override\n    public void loop() {\n");
            out.append(indent(rewriteUuidRefs(loopBody, null), 2)).append("\n");
            out.append("    }\n\n");
        }

        out.append("}\n");
        return out.toString();
    }

    // ---------------------------------------------------------------
    // Field declaration extraction
    // ---------------------------------------------------------------

    private record FieldDecl(String type, String name, String rawInitializer) {}

    /**
     * Finds lines like: Actor aston = #(2hg8ajf37gds);
     * Skips anything inside init/loop/method bodies by only scanning
     * top-level statements (depth 0 relative to the class body) that
     * end in ';' and start with a known type keyword.
     */
    private List<FieldDecl> extractFieldDecls(String classBody) {
        List<FieldDecl> fields = new ArrayList<>();
        // top-level only: split on statements at brace-depth 0, ending in ';'
        for (String stmt : topLevelStatements(classBody)) {
            Matcher m = Pattern.compile(
                    "^(Actor|Light|Camera)\\s+([A-Za-z_][A-Za-z0-9_]*)\\s*=\\s*(.+);$",
                    Pattern.DOTALL
            ).matcher(stmt.trim());
            if (m.matches()) {
                fields.add(new FieldDecl(m.group(1), m.group(2), m.group(3).trim()));
            }
        }
        return fields;
    }

    /**
     * Splits the class body into top-level statements/blocks (depth 0),
     * respecting comments and strings via LbScanner-style skipping.
     * A "statement" ends at ';' at depth 0; a "block" is skipped whole
     * when a '{' is seen at depth 0 (methods are handled separately).
     */
    private List<String> topLevelStatements(String body) {
        List<String> result = new ArrayList<>();
        int depth = 0;
        int stmtStart = 0;
        int i = 0;
        while (i < body.length()) {
            char c = body.charAt(i);

            if (c == '/' && i + 1 < body.length() && body.charAt(i + 1) == '/') {
                int nl = body.indexOf('\n', i);
                i = (nl == -1) ? body.length() : nl + 1;
                continue;
            }
            if (c == '/' && i + 1 < body.length() && body.charAt(i + 1) == '*') {
                int end = body.indexOf("*/", i + 2);
                i = (end == -1) ? body.length() : end + 2;
                continue;
            }
            if (c == '"') {
                i++;
                while (i < body.length() && body.charAt(i) != '"') {
                    if (body.charAt(i) == '\\') i++;
                    i++;
                }
                i++;
                continue;
            }

            if (c == '{') {
                if (depth == 0) {
                    // This is a method/block, not a field decl; skip it entirely.
                    LbScanner s = new LbScanner(body);
                    int close = s.findMatchingBrace(i);
                    i = (close == -1) ? body.length() : close + 1;
                    stmtStart = i;
                    continue;
                }
                depth++;
            } else if (c == '}') {
                depth--;
            } else if (c == ';' && depth == 0) {
                result.add(body.substring(stmtStart, i + 1));
                stmtStart = i + 1;
            }
            i++;
        }
        return result;
    }

    // ---------------------------------------------------------------
    // Custom method extraction (anything that isn't init/loop/a field)
    // ---------------------------------------------------------------

    private List<String> extractCustomMethods(String classBody, List<FieldDecl> fields) {
        List<String> methods = new ArrayList<>();
        Matcher m = Pattern.compile(
                "\\b(void|float|int|double|boolean|String)\\s+([A-Za-z_][A-Za-z0-9_]*)\\s*\\(([^)]*)\\)\\s*\\{"
        ).matcher(classBody);

        while (m.find()) {
            String name = m.group(2);
            if (name.equals("init") || name.equals("loop")) continue;

            int braceIdx = m.end() - 1;
            LbScanner s = new LbScanner(classBody);
            int close = s.findMatchingBrace(braceIdx);
            if (close == -1) continue;

            String signature = classBody.substring(m.start(), braceIdx + 1);
            String methodBody = classBody.substring(braceIdx + 1, close);

            String rewrittenBody = rewriteUuidRefs(methodBody, null);
            methods.add(signature + "\n" + indent(rewrittenBody.trim(), 1) + "\n}");
        }
        return methods;
    }

    // ---------------------------------------------------------------
    // #(uuid) -> wardrobe.getId(Actor.Type.X, "uuid") rewriting
    // ---------------------------------------------------------------

    /**
     * Rewrites #(uuid) tokens into wardrobe.getId(...) calls, skipping
     * comments and string literals. If declaredType is non-null, that
     * type is used for the enum constant (field declarations, where we
     * know the type from the left-hand side). If null, the type is
     * inferred as ACTOR by default since standalone #() usage without a
     * declared type is ambiguous — flagged for the user to fix.
     */
    private String rewriteUuidRefs(String text, String declaredType) {
        StringBuilder out = new StringBuilder();
        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);

            if (c == '/' && i + 1 < text.length() && text.charAt(i + 1) == '/') {
                int nl = text.indexOf('\n', i);
                int end = (nl == -1) ? text.length() : nl + 1;
                out.append(text, i, end);
                i = end;
                continue;
            }
            if (c == '"') {
                int j = i + 1;
                while (j < text.length() && text.charAt(j) != '"') {
                    if (text.charAt(j) == '\\') j++;
                    j++;
                }
                j = Math.min(j + 1, text.length());
                out.append(text, i, j);
                i = j;
                continue;
            }

            if (c == '#' && i + 1 < text.length() && text.charAt(i + 1) == '(') {
                int close = text.indexOf(')', i + 2);
                if (close != -1) {
                    String uuid = text.substring(i + 2, close).trim();
                    String enumType = TYPE_TO_ENUM.getOrDefault(declaredType, "Actor.Type.ACTOR");
                    out.append("wardrobe.getId(").append(enumType).append(", \"").append(uuid).append("\")");
                    i = close + 1;
                    continue;
                }
            }

            out.append(c);
            i++;
        }
        return out.toString();
    }

    // ---------------------------------------------------------------
    // setScene({ a }, { b }, { c }) -> setScene(new Actor[]{a}, ...) rewriting
    // ---------------------------------------------------------------

    /**
     * Rewrites setScene({ x, y }, { z }, { w }) argument groups into
     * proper Java array literals, since bare { } isn't valid Java outside
     * a declaration context. Infers array element type by position
     * (Actor, Light, Camera) matching LightBulb's fixed setScene signature.
     */
    private String rewriteSetScene(String text) {
        String[] arrayTypes = { "Actor", "Light", "Camera" };
        Matcher m = Pattern.compile("setScene\\s*\\(").matcher(text);
        StringBuilder out = new StringBuilder();
        int lastEnd = 0;

        while (m.find()) {
            out.append(text, lastEnd, m.start());
            int parenStart = m.end() - 1;
            int parenEnd = findMatchingParen(text, parenStart);
            if (parenEnd == -1) {
                out.append(text.substring(m.start()));
                lastEnd = text.length();
                break;
            }

            String argsText = text.substring(parenStart + 1, parenEnd);
            List<String> groups = splitTopLevelBraceGroups(argsText);

            StringBuilder rewritten = new StringBuilder("setScene(");
            for (int idx = 0; idx < groups.size(); idx++) {
                String inner = groups.get(idx).trim();
                inner = inner.substring(1, inner.length() - 1).trim(); // strip { }
                String type = idx < arrayTypes.length ? arrayTypes[idx] : "Actor";
                rewritten.append("new ").append(type).append("[]{ ").append(inner).append(" }");
                if (idx < groups.size() - 1) rewritten.append(", ");
            }
            rewritten.append(")");

            out.append(rewritten);
            lastEnd = parenEnd + 1;
        }
        out.append(text.substring(lastEnd));
        return out.toString();
    }

    private List<String> splitTopLevelBraceGroups(String argsText) {
        List<String> groups = new ArrayList<>();
        int i = 0;
        while (i < argsText.length()) {
            char c = argsText.charAt(i);
            if (c == '{') {
                LbScanner s = new LbScanner(argsText);
                int close = s.findMatchingBrace(i);
                if (close == -1) break;
                groups.add(argsText.substring(i, close + 1));
                i = close + 1;
            } else {
                i++;
            }
        }
        return groups;
    }

    private int findMatchingParen(String text, int openIdx) {
        int depth = 0;
        for (int i = openIdx; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '(') depth++;
            else if (c == ')') {
                depth--;
                if (depth == 0) return i;
            }
        }
        return -1;
    }

    // ---------------------------------------------------------------
    // Formatting helper
    // ---------------------------------------------------------------

    private String indent(String text, int levels) {
        String pad = "    ".repeat(levels);
        StringBuilder out = new StringBuilder();
        for (String line : text.split("\n", -1)) {
            out.append(line.isBlank() ? "" : pad + line).append("\n");
        }
        // trim trailing newline we added
        if (out.length() > 0 && out.charAt(out.length() - 1) == '\n') {
            out.setLength(out.length() - 1);
        }
        return out.toString();
    }

    // ---------------------------------------------------------------
    // CLI entry point: converts every .lb file in a resources folder
    // ---------------------------------------------------------------

    public static void main(String[] args) throws IOException {
        Path resourcesDir = Path.of(args.length > 0 ? args[0] : "src/main/resources/scripts");
        Path srcDir = Path.of(args.length > 1 ? args[1] : "src/main/java/cryotheatre/generated");

        if (!Files.isDirectory(resourcesDir)) {
            System.err.println("Resources folder not found: " + resourcesDir.toAbsolutePath());
            return;
        }

        try (var stream = Files.list(resourcesDir)) {
            List<Path> lbFiles = stream.filter(p -> p.toString().endsWith(".lb")).toList();
            if (lbFiles.isEmpty()) {
                System.out.println("No .lb files found in " + resourcesDir.toAbsolutePath());
                return;
            }
            for (Path lbFile : lbFiles) {
                try {
                    Path written = transpileFile(lbFile, srcDir);
                    System.out.println("Transpiled " + lbFile.getFileName() + " -> " + written);
                } catch (Exception e) {
                    System.err.println("Failed to transpile " + lbFile.getFileName() + ": " + e.getMessage());
                }
            }
        }
    }

    public class LbScanner {

        private final String src;

        public LbScanner(String src) {
            this.src = src;
        }

        public int findMatchingBrace(int openBraceIndex) {
            if (src.charAt(openBraceIndex) != '{') {
                throw new IllegalArgumentException("Index " + openBraceIndex + " is not a '{'");
            }

            int depth = 0;
            int i = openBraceIndex;

            while (i < src.length()) {
                char c = src.charAt(i);

                if (c == '/' && i + 1 < src.length() && src.charAt(i + 1) == '/') {
                    int nl = src.indexOf('\n', i);
                    i = (nl == -1) ? src.length() : nl + 1;
                    continue;
                }
                if (c == '/' && i + 1 < src.length() && src.charAt(i + 1) == '*') {
                    int end = src.indexOf("*/", i + 2);
                    i = (end == -1) ? src.length() : end + 2;
                    continue;
                }
                if (c == '"') {
                    i++;
                    while (i < src.length()) {
                        if (src.charAt(i) == '\\') { i += 2; continue; }
                        if (src.charAt(i) == '"') { i++; break; }
                        i++;
                    }
                    continue;
                }
                if (c == '\'') {
                    i++;
                    while (i < src.length()) {
                        if (src.charAt(i) == '\\') { i += 2; continue; }
                        if (src.charAt(i) == '\'') { i++; break; }
                        i++;
                    }
                    continue;
                }

                if (c == '{') {
                    depth++;
                } else if (c == '}') {
                    depth--;
                    if (depth == 0) return i;
                }

                i++;
            }
            return -1;
        }

        public String findBlockBody(String blockName) {
            int i = 0;
            while (i < src.length()) {
                char c = src.charAt(i);

                if (c == '/' && i + 1 < src.length() && src.charAt(i + 1) == '/') {
                    int nl = src.indexOf('\n', i);
                    i = (nl == -1) ? src.length() : nl + 1;
                    continue;
                }
                if (c == '/' && i + 1 < src.length() && src.charAt(i + 1) == '*') {
                    int end = src.indexOf("*/", i + 2);
                    i = (end == -1) ? src.length() : end + 2;
                    continue;
                }
                if (c == '"') {
                    i++;
                    while (i < src.length() && src.charAt(i) != '"') {
                        if (src.charAt(i) == '\\') i++;
                        i++;
                    }
                    i++;
                    continue;
                }

                if (src.startsWith(blockName, i)) {
                    boolean wordBoundaryBefore = (i == 0) || !Character.isLetterOrDigit(src.charAt(i - 1));
                    int after = i + blockName.length();
                    boolean wordBoundaryAfter = after < src.length() && !Character.isLetterOrDigit(src.charAt(after));

                    if (wordBoundaryBefore && wordBoundaryAfter) {
                        int brace = src.indexOf('{', after);
                        if (brace != -1 && src.substring(after, brace).isBlank()) {
                            int close = findMatchingBrace(brace);
                            if (close != -1) {
                                return src.substring(brace + 1, close).trim();
                            }
                        }
                    }
                }
                i++;
            }
            return null;
        }
    }
}