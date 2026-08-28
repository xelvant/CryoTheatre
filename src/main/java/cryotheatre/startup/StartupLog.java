package cryotheatre.startup;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.Charset;
import java.util.function.Consumer;

/**
 * Taps System.out/System.err before the engine boots: every line is still written
 * to the original console, but complete lines are also handed to a sink (the
 * {@link StartupScreen} log queue) so the startup card can display the real boot logs.
 *
 * Closed with try-with-resources in Main so the original streams are restored.
 */
public final class StartupLog implements AutoCloseable {

    private final PrintStream originalOut;
    private final PrintStream originalErr;
    private final Consumer<String> sink;
    private final Charset charset = Charset.defaultCharset();
    private final ByteArrayOutputStream pending = new ByteArrayOutputStream();

    public StartupLog(Consumer<String> sink) {
        this.sink = sink;
        this.originalOut = System.out;
        this.originalErr = System.err;
        System.setOut(new PrintStream(new Tee(originalOut), true));
        System.setErr(new PrintStream(new Tee(originalErr), true));
    }

    private final class Tee extends OutputStream {
        private final OutputStream target;

        Tee(OutputStream target) {
            this.target = target;
        }

        @Override
        public void write(int b) throws IOException {
            write(new byte[]{(byte) b}, 0, 1);
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            target.write(b, off, len);
            for (int i = off; i < off + len; i++) {
                byte v = b[i];
                if (v == '\n') {
                    String line = pending.toString(charset);
                    pending.reset();
                    if (!line.isBlank()) sink.accept(line);
                } else if (v != '\r') {
                    pending.write(v);
                }
            }
        }

        @Override
        public void flush() throws IOException {
            target.flush();
        }
    }

    @Override
    public void close() {
        System.setOut(originalOut);
        System.setErr(originalErr);
    }
}
