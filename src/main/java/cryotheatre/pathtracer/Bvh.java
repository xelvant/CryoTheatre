package cryotheatre.pathtracer;

public final class Bvh {
    private BvhNode[] nodes;
    private int nodeCount;
    private int rootIndex;

    private PathTriangle[] buildPrims;
    private int[] primIndices;

    private static final int MAX_LEAF_SIZE = 8;
    private static final int COST_TRAVERSAL = 1;
    private static final float COST_INTERSECT = 1f;

    public BvhNode[] nodes() { return nodes; }
    public int nodeCount() { return nodeCount; }
    public int rootIndex() { return rootIndex; }
    public int[] primIndices() { return primIndices; }
    public void build(PathTriangle[] triangles) {
        int n = triangles.length;
        if (n == 0) {
            nodes = new BvhNode[0];
            nodeCount = 0;
            rootIndex = -1;
            return;
        }

        buildPrims = triangles;
        primIndices = new int[n];
        for (int i = 0; i < n; i++) primIndices[i] = i;

        nodes = new BvhNode[2 * n];
        nodeCount = 0;
        rootIndex = buildRecursive(0, n, 0);
    }

    private int buildRecursive(int start, int end, int depth) {
        int count = end - start;
        Aabb nodeAabb = new Aabb();
        for (int i = start; i < end; i++) {
            nodeAabb.expandToInclude(buildPrims[primIndices[i]].aabb);
        }

        if (count <= MAX_LEAF_SIZE) {
            int idx = nodeCount++;
            nodes[idx] = new BvhNode(nodeAabb, start, count, true);
            return idx;
        }

        int axis = nodeAabb.maximumExtent();
        int mid = start;
        if (count <= 8) {
            // Insertion sort — tiny N, no allocation
            for (int i = start + 1; i < end; i++) {
                int key = primIndices[i];
                float keyVal = buildPrims[key].aabb.centroid().get(axis);
                int j = i - 1;
                while (j >= start) {
                    float jVal = buildPrims[primIndices[j]].aabb.centroid().get(axis);
                    if (jVal <= keyVal) break;
                    primIndices[j + 1] = primIndices[j];
                    j--;
                }
                primIndices[j + 1] = key;
            }
            mid = start + count / 2;
        } else {
            mid = sahSplit(start, end, axis);
        }

        if (mid == start || mid == end) {
            mid = start + count / 2;
        }

        int left = buildRecursive(start, mid, depth + 1);
        int right = buildRecursive(mid, end, depth + 1);

        int idx = nodeCount++;
        nodes[idx] = new BvhNode(nodeAabb, left, right, false);
        return idx;
    }

    private int sahSplit(int start, int end, int axis) {
        int count = end - start;
        Aabb totalAabb = new Aabb();
        float[] centroids = new float[count];
        for (int i = 0; i < count; i++) {
            int pi = primIndices[start + i];
            totalAabb.expandToInclude(buildPrims[pi].aabb);
            centroids[i] = buildPrims[pi].aabb.centroid().get(axis);
        }

        int buckets = 12;
        float[] bucketArea = new float[buckets];
        int[] bucketCount = new int[buckets];
        Aabb[] bucketBounds = new Aabb[buckets];
        for (int b = 0; b < buckets; b++) {
            bucketBounds[b] = new Aabb();
        }

        float axisMin = Float.POSITIVE_INFINITY, axisMax = Float.NEGATIVE_INFINITY;
        for (float c : centroids) {
            if (c < axisMin) axisMin = c;
            if (c > axisMax) axisMax = c;
        }
        float axisRange = axisMax - axisMin;
        if (axisRange < 1e-8f) {
            return start + count / 2;
        }

        for (int i = 0; i < count; i++) {
            int bi = (int) ((centroids[i] - axisMin) / axisRange * (buckets - 1));
            bi = Math.max(0, Math.min(buckets - 1, bi));
            bucketCount[bi]++;
            bucketBounds[bi].expandToInclude(buildPrims[primIndices[start + i]].aabb);
        }

        for (int b = 0; b < buckets; b++) {
            bucketArea[b] = bucketCount[b] > 0 ? bucketBounds[b].surfaceArea() : 0f;
        }

        float bestCost = Float.POSITIVE_INFINITY;
        int bestSplit = buckets / 2;
        for (int s = 1; s < buckets; s++) {
            Aabb leftBounds = new Aabb();
            Aabb rightBounds = new Aabb();
            int leftCount = 0, rightCount = 0;
            for (int b = 0; b < s; b++) {
                leftBounds.expandToInclude(bucketBounds[b]);
                leftCount += bucketCount[b];
            }
            for (int b = s; b < buckets; b++) {
                rightBounds.expandToInclude(bucketBounds[b]);
                rightCount += bucketCount[b];
            }
            if (leftCount == 0 || rightCount == 0) continue;
            float cost = COST_TRAVERSAL + (leftCount * leftBounds.surfaceArea() + rightCount * rightBounds.surfaceArea())
                    / totalAabb.surfaceArea() * COST_INTERSECT;
            if (cost < bestCost) {
                bestCost = cost;
                bestSplit = s;
            }
        }

        float splitPos = axisMin + (float) bestSplit / (buckets - 1) * axisRange;
        int mid = start;
        for (int i = start; i < end; i++) {
            float c = buildPrims[primIndices[i]].aabb.centroid().get(axis);
            if (c < splitPos) {
                int tmp = primIndices[mid];
                primIndices[mid] = primIndices[i];
                primIndices[i] = tmp;
                mid++;
            }
        }
        if (mid == start) mid = start + count / 2;
        return mid;
    }

    /** Stack-based closest-hit traversal. Returns t or -1. Sets triOut to the hit triangle index. */
    public float intersect(float ox, float oy, float oz, float dx, float dy, float dz,
                           PathTriangle[] triangles, float[] baryOut, int[] triOut) {
        if (nodeCount == 0) return -1f;

        float invDx = safeInv(dx);
        float invDy = safeInv(dy);
        float invDz = safeInv(dz);

        float closestT = Float.POSITIVE_INFINITY;
        int[] stack = new int[64];
        int sp = 0;
        stack[sp++] = rootIndex;

        float[] tmpBary = new float[3];

        while (sp > 0) {
            BvhNode node = nodes[stack[--sp]];
            if (node.isLeaf) {
                for (int i = 0; i < node.count; i++) {
                    int pi = primIndices[node.leftFirst + i];
                    float t = triangles[pi].intersect(ox, oy, oz, dx, dy, dz, tmpBary);
                    if (t > 0f && t < closestT) {
                        closestT = t;
                        baryOut[0] = tmpBary[0];
                        baryOut[1] = tmpBary[1];
                        baryOut[2] = tmpBary[2];
                        triOut[0] = pi;
                    }
                }
            } else {
                int leftIndex = node.leftFirst;
                int rightIndex = node.count;
                float tLeft = nodes[leftIndex].aabb.intersect(ox, oy, oz, invDx, invDy, invDz);
                float tRight = nodes[rightIndex].aabb.intersect(ox, oy, oz, invDx, invDy, invDz);
                if (tLeft > tRight) {
                    int tmpIndex = leftIndex;
                    leftIndex = rightIndex;
                    rightIndex = tmpIndex;
                    float tTmp = tLeft;
                    tLeft = tRight;
                    tRight = tTmp;
                }
                if (tRight >= 0f && tRight < closestT) {
                    stack[sp++] = rightIndex;
                }
                if (tLeft >= 0f && tLeft < closestT) {
                    stack[sp++] = leftIndex;
                }
            }
        }
        return closestT < Float.POSITIVE_INFINITY ? closestT : -1f;
    }

    /** Quick shadow test — returns true if any triangle occludes the ray. */
    public boolean shadowTest(float ox, float oy, float oz, float dx, float dy, float dz,
                              float maxDist, PathTriangle[] triangles) {
        if (nodeCount == 0) return false;

        float invDx = safeInv(dx);
        float invDy = safeInv(dy);
        float invDz = safeInv(dz);

        int[] stack = new int[64];
        int sp = 0;
        stack[sp++] = rootIndex;
        float[] dummy = new float[3];

        while (sp > 0) {
            BvhNode node = nodes[stack[--sp]];
            if (node.isLeaf) {
                for (int i = 0; i < node.count; i++) {
                    int pi = primIndices[node.leftFirst + i];
                    float t = triangles[pi].intersect(ox, oy, oz, dx, dy, dz, dummy);
                    if (t > 0f && t < maxDist) return true;
                }
            } else {
                int leftIndex = node.leftFirst;
                int rightIndex = node.count;
                float tLeft = nodes[leftIndex].aabb.intersect(ox, oy, oz, invDx, invDy, invDz);
                float tRight = nodes[rightIndex].aabb.intersect(ox, oy, oz, invDx, invDy, invDz);
                if (tLeft > tRight) {
                    int tmpIndex = leftIndex;
                    leftIndex = rightIndex;
                    rightIndex = tmpIndex;
                    float tTmp = tLeft;
                    tLeft = tRight;
                    tRight = tTmp;
                }
                if (tRight >= 0f && tRight < maxDist) {
                    stack[sp++] = rightIndex;
                }
                if (tLeft >= 0f && tLeft < maxDist) {
                    stack[sp++] = leftIndex;
                }
            }
        }
        return false;
    }

    private static float safeInv(float value) {
        if (Math.abs(value) > 1e-20f) return 1f / value;
        return value < 0f ? Float.NEGATIVE_INFINITY : Float.POSITIVE_INFINITY;
    }

}
