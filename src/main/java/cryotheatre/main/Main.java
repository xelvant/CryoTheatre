package cryotheatre.main;

import cryotheatre.startup.StartupLog;
import cryotheatre.startup.StartupScreen;

public class Main {
    public static void main(String[] args) {
        StartupScreen startup = new StartupScreen();
        try (StartupLog tee = new StartupLog(startup::pushLog);
             Iteration engine = new Iteration(startup)) {
            engine.run();
        } catch (StartupScreen.StartupCancelledException e) {
            // The startup card was closed (X / ESC) — quit cleanly, no error dump.
            startup.dispose();
        } catch (RuntimeException e) {
            e.printStackTrace();
            System.exit(1);
        }
        // The Swing EDT is a non-daemon thread; without this the JVM lingers after the editor quits.
        System.exit(0);
    }
}
