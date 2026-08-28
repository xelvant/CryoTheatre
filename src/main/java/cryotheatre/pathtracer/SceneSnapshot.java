package cryotheatre.pathtracer;

import cryotheatre.audience.Wardrobe;
import cryotheatre.audience.SceneCamera;
import cryotheatre.core.Light;
import cryotheatre.core.Mesh;
import cryotheatre.main.Iteration;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;

public final class SceneSnapshot {
    public final PathTriangle[] triangles;
    public final PathMaterial[] materials;
    public final PathLight[] lights;
    public final PathCamera camera;

    public SceneSnapshot(PathTriangle[] triangles, PathMaterial[] materials,
                         PathLight[] lights, PathCamera camera) {
        this.triangles = triangles;
        this.materials = materials;
        this.lights = lights;
        this.camera = camera;
    }

    public static SceneSnapshot extract(Iteration iter, int outputWidth, int outputHeight) {
        List<PathTriangle> allTris = new ArrayList<>();
        List<PathMaterial> allMats = new ArrayList<>();

        Wardrobe wardrobe = iter.wardrobe;
        for (Mesh mesh : wardrobe.loader.meshes) {
            if (mesh.actor() != null && !wardrobe.isLive(mesh.actor())) continue;
            extractMesh(mesh, allTris, allMats);
        }

        List<PathLight> lightList = new ArrayList<>();
        Light dir = iter.spotlight.directionalLight();
        lightList.add(PathLight.directional(new Vector3f(dir.direction()),
                new Vector3f(dir.color()), dir.intensity()));
        for (Light pl : iter.spotlight.pointLightList()) {
            lightList.add(PathLight.point(new Vector3f(pl.position()),
                    new Vector3f(pl.color()), pl.intensity(), pl.radius()));
        }
        for (Light sl : iter.spotlight.spotLightList()) {
            lightList.add(PathLight.spot(new Vector3f(sl.position()),
                    new Vector3f(sl.direction()), new Vector3f(sl.color()),
                    sl.intensity(), sl.radius(), sl.coneAngleCos()));
        }

        SceneCamera cam = iter.stage.lastUsedCamera;
        Vector3f camPos = cam != null ? cam.transform().position() : iter.lens.getPosition();
        Vector3f forward = cam != null ? cam.forward() : iter.lens.getForward();
        Vector3f up = new Vector3f(0, 1, 0);
        PathCamera camera = new PathCamera(camPos, forward, up,
                cam != null ? cam.fovDegrees() : (float) Math.toDegrees(iter.lens.getFov()), outputWidth, outputHeight);

        return new SceneSnapshot(
                allTris.toArray(new PathTriangle[0]),
                allMats.toArray(new PathMaterial[0]),
                lightList.toArray(new PathLight[0]),
                camera);
    }

    private static void extractMesh(Mesh mesh, List<PathTriangle> allTris, List<PathMaterial> allMats) {
        if (mesh == null || mesh.isOffline()) return;

        float[] verts = mesh.cpuVertices();
        int[] indices = mesh.cpuIndices();
        if (verts == null || indices == null || indices.length < 3) return;

        PathMaterial mat = buildMaterial(mesh);
        int matIndex = allMats.size();
        allMats.add(mat);

        Matrix4f model = mesh.transform().toMatrix();
        Matrix4f normalMat = new Matrix4f(model);
        if (Math.abs(normalMat.determinant()) > 1e-12f) {
            normalMat.invert().transpose();
        } else {
            normalMat.identity();
        }

        int vertexCount = verts.length / PathTriangle.STRIDE;
        int triCount = indices.length / 3;
        for (int t = 0; t < triCount; t++) {
            int i0 = indices[t * 3], i1 = indices[t * 3 + 1], i2 = indices[t * 3 + 2];
            if (!validIndex(i0, vertexCount) || !validIndex(i1, vertexCount) || !validIndex(i2, vertexCount)) {
                continue;
            }

            float[] wv = new float[PathTriangle.STRIDE * 3];
            writeVert(wv, 0, model, normalMat, verts, i0);
            writeVert(wv, PathTriangle.STRIDE, model, normalMat, verts, i1);
            writeVert(wv, PathTriangle.STRIDE * 2, model, normalMat, verts, i2);

            PathTriangle tri = new PathTriangle(wv, 0, 1, 2, matIndex);
            if (tri.area() > 1e-10f) {
                allTris.add(tri);
            }
        }
    }

    private static PathMaterial buildMaterial(Mesh mesh) {
        var texture = mesh.texture();
        Vector3f ac = texture != null ? texture.averageColor() : new Vector3f(0.8f, 0.8f, 0.8f);
        byte[] rgba = new byte[]{
                (byte) (Math.max(0f, Math.min(1f, ac.x)) * 255f),
                (byte) (Math.max(0f, Math.min(1f, ac.y)) * 255f),
                (byte) (Math.max(0f, Math.min(1f, ac.z)) * 255f),
                (byte) 255
        };
        return new PathMaterial(rgba, 1, 1, mesh.roughness(), mesh.metallic(), new Vector3f());
    }

    private static boolean validIndex(int index, int vertexCount) {
        return index >= 0 && index < vertexCount;
    }

    private static void writeVert(float[] out, int off, Matrix4f model, Matrix4f normalMat,
                                  float[] verts, int vi) {
        int s = PathTriangle.STRIDE;
        int b = vi * s;
        Vector3f pos = new Vector3f(verts[b], verts[b+1], verts[b+2]).mulPosition(model);
        Vector3f nrm = new Vector3f(verts[b+3], verts[b+4], verts[b+5]).mulDirection(normalMat).normalize();
        out[off]    = pos.x; out[off+1]  = pos.y; out[off+2]  = pos.z;
        out[off+3]  = nrm.x; out[off+4]  = nrm.y; out[off+5]  = nrm.z;
        out[off+6]  = verts[b+6]; out[off+7]  = verts[b+7];
        out[off+8]  = verts[b+8]; out[off+9]  = verts[b+9]; out[off+10] = verts[b+10];
    }
}
