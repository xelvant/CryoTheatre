package cryotheatre.pathtracer;

public final class BvhNode {
    public Aabb aabb;
    public int leftFirst;
    public int count;
    public boolean isLeaf;

    public BvhNode() {}

    public BvhNode(Aabb aabb, int leftFirst, int count, boolean isLeaf) {
        this.aabb = aabb;
        this.leftFirst = leftFirst;
        this.count = count;
        this.isLeaf = isLeaf;
    }
}
