package cryotheatre.pathtracer;

public final class PathTracerSettings {
    public int spp = 256;
    public int maxBounces = 5;
    public int tileSize = 32;
    public int outputWidth = 1920;
    public int outputHeight = 1080;
    public String outputPath = System.getProperty("user.home") + "/Desktop";
    public float saturation = 1.0f;
    public int tonemap = 2; // 0=none 1=ACES 2=AgX

    public PathTracerSettings() {}
}
