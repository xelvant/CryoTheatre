package cryotheatre.pathtracer;

import org.joml.Vector3f;

import java.util.concurrent.ThreadLocalRandom;

public final class Integrator {
    private static final float PI = 3.14159265f;
    private static final float RR_START = 3f;
    private static final float EPSILON = 0.001f;
    private static final float AMBIENT_STRENGTH = 0.08f;
    private static final ThreadLocal<float[]> SHADOW_OX = ThreadLocal.withInitial(() -> new float[1]);
    private static final ThreadLocal<float[]> SHADOW_OY = ThreadLocal.withInitial(() -> new float[1]);
    private static final ThreadLocal<float[]> SHADOW_OZ = ThreadLocal.withInitial(() -> new float[1]);
    private static final ThreadLocal<float[]> SHADOW_DX = ThreadLocal.withInitial(() -> new float[1]);
    private static final ThreadLocal<float[]> SHADOW_DY = ThreadLocal.withInitial(() -> new float[1]);
    private static final ThreadLocal<float[]> SHADOW_DZ = ThreadLocal.withInitial(() -> new float[1]);
    private static final ThreadLocal<float[]> SHADOW_DIST = ThreadLocal.withInitial(() -> new float[1]);
    private static final ThreadLocal<float[]> SAMPLE_DIR = ThreadLocal.withInitial(() -> new float[3]);
    private static final ThreadLocal<float[]> BARY = ThreadLocal.withInitial(() -> new float[3]);
    private static final ThreadLocal<int[]> TRI_IDX = ThreadLocal.withInitial(() -> new int[1]);

    public static Vector3f trace(float ox, float oy, float oz, float dx, float dy, float dz,
                                 SceneSnapshot scene, int maxBounces, Bvh bvh) {
        Vector3f throughput = new Vector3f(1f, 1f, 1f);
        Vector3f radiance = new Vector3f();
        float curOx = ox, curOy = oy, curOz = oz;
        float curDx = dx, curDy = dy, curDz = dz;

        for (int bounce = 0; bounce <= maxBounces; bounce++) {
            float t = bvh.intersect(curOx, curOy, curOz, curDx, curDy, curDz,
                    scene.triangles, BARY.get(), TRI_IDX.get());
            if (t < 0f) {
                radiance.add(throughput.mul(0.15f, 0.25f, 0.4f));
                break;
            }

            float[] bary = BARY.get();
            PathTriangle hit = scene.triangles[TRI_IDX.get()[0]];
            PathMaterial mat = scene.materials[hit.materialIndex];
            float hx = curOx + curDx * t;
            float hy = curOy + curDy * t;
            float hz = curOz + curDz * t;

            Vector3f shadingN = hit.normalAt(bary[0], bary[1], bary[2]);
            float nDotD = shadingN.x * curDx + shadingN.y * curDy + shadingN.z * curDz;
            if (nDotD > 0f) shadingN.negate();

            Vector3f albedo = mat.sampleDiffuse(hit.uvU(bary[0], bary[1], bary[2]),
                    hit.uvV(bary[0], bary[1], bary[2]));

            float skyWeight = 0.5f + 0.5f * Math.max(-1f, Math.min(1f, shadingN.y));
            radiance.add(new Vector3f(throughput).mul(albedo).mul(AMBIENT_STRENGTH * skyWeight));
            radiance.add(new Vector3f(throughput).mul(mat.emissive));

            // NEE: sample each light
            float[] sox = SHADOW_OX.get();
            float[] soy = SHADOW_OY.get();
            float[] soz = SHADOW_OZ.get();
            float[] sdx = SHADOW_DX.get();
            float[] sdy = SHADOW_DY.get();
            float[] sdz = SHADOW_DZ.get();
            float[] sdist = SHADOW_DIST.get();
            for (PathLight light : scene.lights) {
                Vector3f lp = light.evaluate(new Vector3f(hx, hy, hz), shadingN,
                        sox, soy, soz, sdx, sdy, sdz, sdist);
                if (lp == null) continue;

                boolean blocked = bvh.shadowTest(sox[0], soy[0], soz[0],
                        sdx[0], sdy[0], sdz[0], sdist[0], scene.triangles);
                if (blocked) continue;

                Vector3f bsdf = evaluateBsdf(shadingN, curDx, curDy, curDz,
                        sdx[0], sdy[0], sdz[0], mat, albedo);
                float lightPdf = 1f / scene.lights.length;
                radiance.add(new Vector3f(throughput).mul(lp).mul(bsdf).div(Math.max(lightPdf, 1e-6f)));
            }

            // BSDF sample for next bounce
            float[] newDir = SAMPLE_DIR.get();
            float bsdfPdf = sampleBsdf(shadingN, curDx, curDy, curDz, mat, newDir);
            if (bsdfPdf <= 0f) break;

            Vector3f bsdf = evaluateBsdf(shadingN, curDx, curDy, curDz,
                    newDir[0], newDir[1], newDir[2], mat, albedo);
            float cosTerm = Math.abs(newDir[0] * shadingN.x + newDir[1] * shadingN.y + newDir[2] * shadingN.z);
            throughput.mul(bsdf).mul(cosTerm / Math.max(bsdfPdf, 1e-6f));

            if (throughput.x + throughput.y + throughput.z < 1e-6f) break;

            // Russian roulette
            if (bounce >= RR_START) {
                float maxComp = Math.max(throughput.x, Math.max(throughput.y, throughput.z));
                if (ThreadLocalRandom.current().nextFloat() > maxComp) break;
                throughput.div(maxComp);
            }

            curOx = hx + shadingN.x * EPSILON;
            curOy = hy + shadingN.y * EPSILON;
            curOz = hz + shadingN.z * EPSILON;
            curDx = newDir[0]; curDy = newDir[1]; curDz = newDir[2];
        }
        return radiance;
    }

    private static Vector3f evaluateBsdf(Vector3f n, float inDx, float inDy, float inDz,
                                          float outDx, float outDy, float outDz,
                                          PathMaterial mat, Vector3f albedo) {
        float nDotIn = Math.abs(n.x * inDx + n.y * inDy + n.z * inDz);
        float nDotOut = Math.abs(n.x * outDx + n.y * outDy + n.z * outDz);
        if (nDotIn < 1e-4f || nDotOut < 1e-4f) return new Vector3f();

        float roughness = Math.max(mat.roughness, 0.04f);
        float alpha = roughness * roughness;

        float hDotIn = halfVectorDot(inDx, inDy, inDz, outDx, outDy, outDz, n);

        float D = ggxDistribution(hDotIn, alpha);
        float G = smithGeometry(nDotIn, nDotOut, alpha);
        Vector3f F = fresnelSchlick(hDotIn, mat.metallic, albedo);

        Vector3f specular = new Vector3f(F).mul(D * G / Math.max(4f * nDotIn * nDotOut, 1e-6f));

        Vector3f oneMinusF = new Vector3f(1f).sub(F);
        Vector3f diffuse = new Vector3f(albedo).mul(1f - mat.metallic).mul(oneMinusF).mul(1f / PI);

        return new Vector3f(specular).add(diffuse);
    }

    private static float sampleBsdf(Vector3f n, float inDx, float inDy, float inDz,
                                     PathMaterial mat, float[] outDir) {
        float roughness = Math.max(mat.roughness, 0.04f);
        float alpha = roughness * roughness;
        float r1 = ThreadLocalRandom.current().nextFloat();
        float r2 = ThreadLocalRandom.current().nextFloat();

        float specularWeight = 1f / (1f + (1f - mat.metallic));
        boolean sampleSpecular = r1 < specularWeight;
        if (sampleSpecular) {
            r1 = r1 / specularWeight;
        } else {
            r1 = (r1 - specularWeight) / (1f - specularWeight);
        }

        if (sampleSpecular) {
            float hDotV = (float) Math.sqrt((1f - r2) / (1f + (alpha * alpha - 1f) * r2));
            float sinTheta = (float) Math.sqrt(Math.max(0f, 1f - hDotV * hDotV));
            float phi = 2f * PI * r1;
            float hx = sinTheta * (float) Math.cos(phi);
            float hy = hDotV;
            float hz = sinTheta * (float) Math.sin(phi);
            Vector3f h = localToWorld(hx, hy, hz, n);
            float vDotH = Math.abs(inDx * h.x + inDy * h.y + inDz * h.z);
            float nDotH = Math.abs(n.x * h.x + n.y * h.y + n.z * h.z);
            if (vDotH < 1e-4f) return 0f;
            float rfx = inDx - 2f * vDotH * h.x;
            float rfy = inDy - 2f * vDotH * h.y;
            float rfz = inDz - 2f * vDotH * h.z;
            float rlen = (float) Math.sqrt(rfx * rfx + rfy * rfy + rfz * rfz);
            outDir[0] = rfx / rlen; outDir[1] = rfy / rlen; outDir[2] = rfz / rlen;
            float pdf = ggxDistribution(nDotH, alpha) * nDotH / Math.max(4f * vDotH, 1e-6f);
            return pdf;
        } else {
            float cosTheta = (float) Math.sqrt(1f - r2);
            float sinTheta = (float) Math.sqrt(r2);
            float phi = 2f * PI * r1;
            float lx = sinTheta * (float) Math.cos(phi);
            float ly = cosTheta;
            float lz = sinTheta * (float) Math.sin(phi);
            Vector3f dir = localToWorld(lx, ly, lz, n);
            float ndotl = dir.x * n.x + dir.y * n.y + dir.z * n.z;
            if (ndotl < 0f) { dir.negate(); ndotl = -ndotl; }
            outDir[0] = dir.x; outDir[1] = dir.y; outDir[2] = dir.z;
            return cosTheta / PI;
        }
    }

    private static float ggxDistribution(float hDotN, float alpha) {
        float a2 = alpha * alpha;
        float d = hDotN * hDotN * (a2 - 1f) + 1f;
        return a2 / (PI * d * d);
    }

    private static float smithGeometry(float nDotV, float nDotL, float alpha) {
        float k = (alpha + 1f) * (alpha + 1f) / 8f;
        float g1 = nDotV / (nDotV * (1f - k) + k);
        float g2 = nDotL / (nDotL * (1f - k) + k);
        return g1 * g2;
    }

    private static Vector3f fresnelSchlick(float cosTheta, float metallic, Vector3f albedo) {
        Vector3f f0 = new Vector3f(0.04f).lerp(albedo, metallic);
        float t = 1f - Math.max(0f, cosTheta);
        float t5 = t * t * t * t * t;
        return new Vector3f(f0).add(new Vector3f(1f).sub(f0).mul(t5));
    }

    private static float halfVectorDot(float ix, float iy, float iz, float ox, float oy, float oz, Vector3f n) {
        float hx = ix + ox, hy = iy + oy, hz = iz + oz;
        float len = (float) Math.sqrt(hx * hx + hy * hy + hz * hz);
        if (len < 1e-6f) return 0f;
        hx /= len; hy /= len; hz /= len;
        return Math.abs(hx * n.x + hy * n.y + hz * n.z);
    }

    private static Vector3f localToWorld(float lx, float ly, float lz, Vector3f n) {
        Vector3f up = Math.abs(n.y) < 0.999f ? new Vector3f(0, 1, 0) : new Vector3f(1, 0, 0);
        Vector3f tangent = new Vector3f(up).cross(n).normalize();
        Vector3f bitangent = new Vector3f(n).cross(tangent);
        return new Vector3f(
                tangent.x * lx + bitangent.x * ly + n.x * lz,
                tangent.y * lx + bitangent.y * ly + n.y * lz,
                tangent.z * lx + bitangent.z * ly + n.z * lz).normalize();
    }
}
