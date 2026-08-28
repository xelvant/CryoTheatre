package cryotheatre.main;

import cryotheatre.audience.Lens;
import cryotheatre.audience.SpotLight;
import cryotheatre.audience.Stage;
import cryotheatre.audience.Wardrobe;
import cryotheatre.core.*;
import cryotheatre.project.Project;
import cryotheatre.project.ProjectManager;
import cryotheatre.startup.StartupScreen;
import cryotheatre.vulkan.*;

import java.io.IOException;

public class Iteration implements AutoCloseable, Runnable {

    // CLASSES ---------------------------------------------------------------------------------------------------------

    public final Window window;
    public final InputHandler input;
    public final VulkanContext vulkan;
    public final Stage stage;
    public final Renderer renderer;
    public final Lens lens;
    public final SpotLight spotlight;
    public final Wardrobe wardrobe;
    public final ProbeManager probeManager;
    public final StartupScreen startup;

    public final LightDebugControls lightDebug;

    // VARIABLES -------------------------------------------------------------------------------------------------------

    public static final String engineName = "CryoTheatre";

    private boolean wasF10Down;
    private boolean wasF3Down;
    private boolean wasF6Down;

    // INIT ------------------------------------------------------------------------------------------------------------

    public Iteration(StartupScreen startup) {

        // THE MAIN DEV OF THIS ENGINE IS CURRENTLY DYING FOR HIS LIFE CHOICES
        // HOLD ON UNTIL UPDATES

        this.startup = startup;

        this.window = new Window();
        this.input = new InputHandler(window);
        window.onFileDrop = input::queueDrops;
        this.vulkan = new VulkanContext(this);
        Loader.ShaderAutoBuild.compileAll("src/main/resources/shaders");
        this.stage = new Stage(this);
        this.lens = new Lens(window);
        this.spotlight = new SpotLight(this);
        this.probeManager = new ProbeManager();
        wardrobe = new Wardrobe(this, vulkan);

//        StartupScreen.Selection sel = startup.showPicker();
//        if (sel == null) {
//            startup.dispose();
//            throw new StartupScreen.StartupCancelledException();
//        }
//        try {
//            if (sel.createNew) {
//                ProjectManager.instance().createProject(sel.projectName);
//            } else {
//                ProjectManager.instance().openProject(sel.projectName);
//            }
//        } catch (IOException e) {
//            startup.dispose();
//            throw new IllegalStateException("Failed to open project '" + sel.projectName + "': " + e.getMessage(), e);
//        }
//        Project project = ProjectManager.instance().current();

        //startup.showProjectLoading(project.name(), project.root().resolve("preview.png"));
        this.renderer = new Renderer(this, vulkan);
        renderer.createEnvironmentLighting("golden_gate");
        wardrobe.onProjectOpened();

        wardrobe.markStartupPopulation();

        startup.holdProjectLoading(100);
        window.show();
        startup.finish();
        this.lightDebug = new LightDebugControls(window, spotlight);
    }

    private ReflectionProbe createCenteredProbe(Wardrobe.Actor actor) {
        var wb = actor.worldBounds();
        float x = (wb[0].x + wb[1].x) * 0.5f;
        float y = (wb[0].y + wb[1].y) * 0.5f;
        float z = (wb[0].z + wb[1].z) * 0.5f;
        return new ReflectionProbe(vulkan, renderer.probeCapturePipeline(), x, y, z);
    }
    // RUNNABLE --------------------------------------------------------------------------------------------------------

    @Override
    public void run() {

        long lastFrameTime = System.nanoTime();
        long lastTime = System.currentTimeMillis();
        int frames = 0;

        while (!window.shouldClose()) {
            long now = System.nanoTime();

            float deltaTime = (now - lastFrameTime) / 1_000_000_000.0f; // FLOAT DELTA TIME
            stage.updateLens(deltaTime);
            lastFrameTime = now;

            input.update();
            window.pollEvents();

            stage.update(deltaTime);
            stage.drawUI(renderer.currentFrame());

            lightDebug.update(deltaTime);
            probeManager.tick(renderer, lens.getPosition(), null);
            renderer.updateActiveProbes(probeManager.selectActiveProbes(lens.getPosition()));

            if (input.F10 && !wasF10Down) {
                RendererSettings.lightingDebugMode = (RendererSettings.lightingDebugMode + 1) % 8;
            }
            wasF10Down = input.F10;

            if (input.F3 && !wasF3Down) {
                RendererSettings.showDebugStats = !RendererSettings.showDebugStats;
            }
            wasF3Down = input.F3;

            if (input.F6 && !wasF6Down) {
                renderer.setFloorVisible(!RendererSettings.showFloor);
            }
            wasF6Down = input.F6;

            // Populate per-frame debug stats
            RendererSettings.deltaTimeMs = deltaTime * 1000.0f;
            RendererSettings.windowWidth = window.getWidth();
            RendererSettings.windowHeight = window.getHeight();

            renderer.run(deltaTime);
            stage.resolvePendingPick();

            frames++; // FRAMES PER SECOND

            long nowMs = System.currentTimeMillis();
            if (nowMs - lastTime >= 1000) {
                frames = 0;
                lastTime = nowMs;
            }
        }
    }

    // CLASSES & RECORDS -----------------------------------------------------------------------------------------------


    // CLOSING ---------------------------------------------------------------------------------------------------------

    @Override
    public void close() {
        renderer.close();
        probeManager.close();
        wardrobe.close();
        spotlight.close();
        vulkan.close();
        window.close();
    }
}

