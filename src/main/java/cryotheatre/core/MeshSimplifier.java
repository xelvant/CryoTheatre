package cryotheatre.core;

import java.util.ArrayList;
import java.util.List;

import static cryotheatre.core.Mesh.MeshData.STRIDE;

/**
 * Greedy quadric-error-metric (QEM) mesh simplification, Garland-Heckbert style.
 * Collapses edges in order of increasing geometric error while keeping the mesh
 * watertight-ish and preserving per-vertex attributes from the surviving endpoint.
 * Used to generate LOD levels for scene meshes.
 */
public final class MeshSimplifier {

    private MeshSimplifier() {}

    private static final int POS = 0, NRM = 3, UV = 6, TAN = 8;
    private static final int MAX_INPUT_TRIANGLES = 400_000;

    /** Returns a simplified MeshData with roughly {@code targetTriangles} triangles (or the input unchanged). */
    public static Mesh.MeshData simplify(Mesh.MeshData data, int targetTriangles) {
        float[] srcVerts = data.vertices();
        int[] srcTris = data.indices();
        if (srcTris.length / 3 <= targetTriangles) return data;
        if (srcTris.length / 3 > MAX_INPUT_TRIANGLES) return data;

        int vertexCount = srcVerts.length / STRIDE;
        int triCount = srcTris.length / 3;

        SimpVertex[] verts = new SimpVertex[vertexCount];
        for (int i = 0; i < vertexCount; i++) {
            int b = i * STRIDE;
            float[] attr = new float[STRIDE];
            System.arraycopy(srcVerts, b, attr, 0, STRIDE);
            verts[i] = new SimpVertex(i, attr);
        }

        SimpTriangle[] tris = new SimpTriangle[triCount];
        for (int i = 0; i < triCount; i++) {
            int a = srcTris[i * 3], b = srcTris[i * 3 + 1], c = srcTris[i * 3 + 2];
            tris[i] = new SimpTriangle(i, a, b, c);
            verts[a].tris.add(i);
            verts[b].tris.add(i);
            verts[c].tris.add(i);
        }

        // accumulate per-vertex quadrics from incident triangle planes
        for (SimpTriangle t : tris) {
            double[] q = triangleQuadric(verts[t.a].pos, verts[t.b].pos, verts[t.cc].pos);
            for (int i = 0; i < 10; i++) {
                verts[t.a].q[i] += q[i];
                verts[t.b].q[i] += q[i];
                verts[t.cc].q[i] += q[i];
            }
        }

        Heap heap = new Heap(vertexCount);
        for (int v = 0; v < vertexCount; v++) {
            verts[v].error = vertexError(verts[v]);
            heap.push(v, (float) verts[v].error);
        }

        int aliveVerts = vertexCount;
        int aliveTris = triCount;

        while (aliveTris > targetTriangles && !heap.isEmpty()) {
            int u = heap.popMin();
            if (verts[u].deleted) continue;

            int v = bestPair(verts[u], verts, tris);
            if (v == -1) continue;

            // collapse v into u (u keeps id, v dies)
            // sum quadrics, mark v dead, repoint triangles
            for (int i = 0; i < 10; i++) verts[u].q[i] += verts[v].q[i];
            verts[v].deleted = true;
            aliveVerts--;

            List<Integer> uTris = verts[u].tris;
            for (int tid : verts[v].tris) {
                SimpTriangle t = tris[tid];
                if (t.deleted) continue;
                int a = t.a, b = t.b, cc = t.cc;
                int dead = a == v ? a : (b == v ? b : cc);
                if (dead == u) { // triangle already touches u — becomes degenerate, drop it
                    t.deleted = true;
                    aliveTris--;
                    continue;
                }
                // replace the dead endpoint with u
                if (a == dead) t.a = u;
                else if (b == dead) t.b = u;
                else t.cc = u;
                // degenerate duplicate-vertex triangle → delete
                if (t.a == t.b || t.b == t.cc || t.a == t.cc) {
                    t.deleted = true;
                    aliveTris--;
                    continue;
                }
                if (!uTris.contains(t.id)) uTris.add(t.id);
            }
            // drop deleted tri ids from u's list
            uTris.removeIf(id -> tris[id].deleted);

            // recompute u's error and push back
            verts[u].error = vertexError(verts[u]);
            heap.push(u, (float) verts[u].error);
        }
        int[] outMap = new int[vertexCount];
        List<float[]> outVerts = new ArrayList<>(aliveVerts);
        int newId = 0;
        for (int i = 0; i < vertexCount; i++) {
            if (verts[i].deleted) { outMap[i] = -1; continue; }
            outMap[i] = newId++;
            outVerts.add(verts[i].attr);
        }
        List<Integer> outTris = new ArrayList<>(aliveTris * 3);
        for (SimpTriangle t : tris) {
            if (t.deleted) continue;
            outTris.add(outMap[t.a]);
            outTris.add(outMap[t.b]);
            outTris.add(outMap[t.cc]);
        }

        float[] outVertices = new float[outVerts.size() * STRIDE];
        for (int i = 0; i < outVerts.size(); i++) {
            System.arraycopy(outVerts.get(i), 0, outVertices, i * STRIDE, STRIDE);
        }
        int[] outIndices = new int[outTris.size()];
        for (int i = 0; i < outTris.size(); i++) outIndices[i] = outTris.get(i);
        return new Mesh.MeshData(outVertices, outIndices);
    }

    // QUADRIC HELPERS ------------------------------------------------------------------------------------------------

    private static double[] triangleQuadric(float[] pa, float[] pb, float[] pc) {
        double ax = pa[POS], ay = pa[POS + 1], az = pa[POS + 2];
        double bx = pb[POS], by = pb[POS + 1], bz = pb[POS + 2];
        double cx = pc[POS], cy = pc[POS + 1], cz = pc[POS + 2];
        double ux = bx - ax, uy = by - ay, uz = bz - az;
        double vx = cx - ax, vy = cy - ay, vz = cz - az;
        double nx = uy * vz - uz * vy;
        double ny = uz * vx - ux * vz;
        double nz = ux * vy - uy * vx;
        double len = Math.sqrt(nx * nx + ny * ny + nz * nz);
        if (len < 1e-9) return new double[10];
        nx /= len; ny /= len; nz /= len;
        double d = -(nx * ax + ny * ay + nz * az);

        // K = p * p^T for p = (n, d)
        double[] q = new double[10];
        q[0] = nx * nx; q[1] = nx * ny; q[2] = nx * nz; q[3] = nx * d;
        q[4] = ny * ny; q[5] = ny * nz; q[6] = ny * d;
        q[7] = nz * nz; q[8] = nz * d;
        q[9] = d * d;
        return q;
    }

    private static double quadricDot(double[] q, double x, double y, double z) {
        // p^T Q p with Q symmetric 4x4 and p=(x,y,z,1)
        return q[0]*x*x + 2*q[1]*x*y + 2*q[2]*x*z + 2*q[3]*x
              + q[4]*y*y + 2*q[5]*y*z + 2*q[6]*y
              + q[7]*z*z + 2*q[8]*z
              + q[9];
    }

    private static double vertexError(SimpVertex v) {
        if (v.q[0] == 0 && v.q[4] == 0 && v.q[7] == 0) return 0;
        return quadricDot(v.q, v.pos[0], v.pos[1], v.pos[2]);
    }

    /** Picks the neighbor of u whose contracted error with u is smallest. */
    private static int bestPair(SimpVertex u, SimpVertex[] verts, SimpTriangle[] tris) {
        int best = -1;
        double bestErr = Double.POSITIVE_INFINITY;
        for (int tid : u.tris) {
            SimpTriangle t = tris[tid];
            if (t.deleted) continue;
            int a = t.a, b = t.b, c = t.cc;
            int[] cands = {a, b, c};
            for (int cand : cands) {
                if (cand == u.id) continue;
                SimpVertex w = verts[cand];
                if (w.deleted) continue;
                double err = pairError(u, w);
                if (err < bestErr) { bestErr = err; best = cand; }
            }
        }
        return best;
    }

    private static double pairError(SimpVertex a, SimpVertex b) {
        double[] q = new double[10];
        for (int i = 0; i < 10; i++) q[i] = a.q[i] + b.q[i];
        double x = a.pos[0], y = a.pos[1], z = a.pos[2];
        return quadricDot(q, x, y, z);
    }

    // CLASSES --------------------------------------------------------------------------------------------------------

    private static final class SimpVertex {
        final int id;
        final float[] attr;   // STRIDE floats, copy of the source row
        final float[] pos;    // convenience ref into attr
        final List<Integer> tris = new ArrayList<>(8);
        double[] q = new double[10];
        double error = 0;
        boolean deleted = false;

        SimpVertex(int id, float[] attr) {
            this.id = id;
            this.attr = attr;
            this.pos = new float[]{attr[POS], attr[POS + 1], attr[POS + 2]};
        }
    }

    private static final class SimpTriangle {
        final int id;
        int a, b, cc;
        boolean deleted = false;

        SimpTriangle(int id, int a, int b, int c) {
            this.id = id;
            this.a = a; this.b = b; this.cc = c;
        }
    }

    /** Minimal indexed min-heap over vertex error values with lazy invalidation. */
    private static final class Heap {
        private final int[] ids;
        private final float[] keys;
        private final int[] pos;
        private int size = 0;

        Heap(int capacity) {
            ids = new int[capacity];
            keys = new float[capacity];
            pos = new int[capacity];
            java.util.Arrays.fill(pos, -1);
        }

        boolean isEmpty() { return size == 0; }

        void push(int id, float key) {
            if (pos[id] != -1) {
                // already queued → update key and sift
                int i = pos[id];
                if (key >= keys[i]) return;
                keys[i] = key;
                siftUp(i);
                return;
            }
            ids[size] = id;
            keys[size] = key;
            pos[id] = size;
            size++;
            siftUp(size - 1);
        }

        int popMin() {
            if (size == 0) return -1;
            int minId = ids[0];
            pos[minId] = -1;
            size--;
            if (size > 0) {
                ids[0] = ids[size];
                keys[0] = keys[size];
                pos[ids[0]] = 0;
                siftDown(0);
            }
            return minId;
        }

        private void siftUp(int i) {
            while (i > 0) {
                int p = (i - 1) >>> 1;
                if (keys[p] <= keys[i]) break;
                swap(i, p);
                i = p;
            }
        }

        private void siftDown(int i) {
            while (true) {
                int l = i * 2 + 1, r = l + 1, m = i;
                if (l < size && keys[l] < keys[m]) m = l;
                if (r < size && keys[r] < keys[m]) m = r;
                if (m == i) break;
                swap(i, m);
                i = m;
            }
        }

        private void swap(int i, int j) {
            int tId = ids[i]; ids[i] = ids[j]; ids[j] = tId;
            float tKey = keys[i]; keys[i] = keys[j]; keys[j] = tKey;
            pos[ids[i]] = i;
            pos[ids[j]] = j;
        }
    }
}
