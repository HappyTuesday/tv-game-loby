package tv.gamelobby.android;

import android.opengl.GLES20;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.Arrays;

/** Position, normal, colour/emission, surface(kind, roughness, metal, scale) and optional UV. */
final class BearRacerMesh {
    static final int FLOATS = 14, FLOATS_UV = 16, STRIDE = FLOATS * 4;
    static final int MAGIC_BRM1 = 0x42524d31, MAGIC_BRM2 = 0x42524d32, MAGIC_BRM3 = 0x42524d33;
    static final int PAINT = 0, ROAD = 1, STONE = 2, WOOD = 3, WATER = 4;
    static final int FUR = 5, RUBBER = 6, METAL = 7, GROUND = 8, FOLIAGE = 9, CONTACT = 10, LIGHTPOOL = 11;
    private final int buffer;
    private final int count;
    private final int floats;
    private final int stride;
    final boolean hasUv;

    BearRacerMesh(float[] vertices) {
        this(vertices, FLOATS);
    }

    BearRacerMesh(float[] vertices, int floats) {
        this.floats = floats;
        this.stride = floats * 4;
        this.hasUv = floats == FLOATS_UV;
        this.count = vertices.length / floats;
        FloatBuffer data = ByteBuffer.allocateDirect(vertices.length * 4)
                .order(ByteOrder.nativeOrder()).asFloatBuffer();
        data.put(vertices).position(0);
        int[] ids = new int[1];
        GLES20.glGenBuffers(1, ids, 0);
        buffer = ids[0];
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, buffer);
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, vertices.length * 4, data,
                GLES20.GL_STATIC_DRAW);
    }

    void draw(int position, int normal, int color, int surface) {
        draw(position, normal, color, surface, -1);
    }

    void draw(int position, int normal, int color, int surface, int uv) {
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, buffer);
        GLES20.glVertexAttribPointer(position, 3, GLES20.GL_FLOAT, false, stride, 0);
        GLES20.glVertexAttribPointer(normal, 3, GLES20.GL_FLOAT, false, stride, 12);
        GLES20.glVertexAttribPointer(color, 4, GLES20.GL_FLOAT, false, stride, 24);
        GLES20.glVertexAttribPointer(surface, 4, GLES20.GL_FLOAT, false, stride, 40);
        if (uv >= 0) {
            if (hasUv) {
                GLES20.glEnableVertexAttribArray(uv);
                GLES20.glVertexAttribPointer(uv, 2, GLES20.GL_FLOAT, false, stride, 56);
            } else {
                GLES20.glDisableVertexAttribArray(uv);
                GLES20.glVertexAttrib2f(uv, -1f, -1f);
            }
        }
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, count);
    }

    void drawDepth(int position) {
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, buffer);
        GLES20.glVertexAttribPointer(position, 3, GLES20.GL_FLOAT, false, stride, 0);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, count);
    }

    void release() {
        GLES20.glDeleteBuffers(1, new int[]{buffer}, 0);
    }

    int bufferId() { return buffer; }

    int stride() { return stride; }

    int floats() { return floats; }

    int bytes() { return count * stride; }

    int vertexCount() { return count; }

    static final class RawMesh {
        final float[] data;
        final int floats;
        final int vertexCount;

        RawMesh(float[] data, int floats) {
            this.data = data;
            this.floats = floats;
            this.vertexCount = data.length / floats;
        }
    }

    static RawMesh loadRaw(InputStream stream) throws IOException {
        DataInputStream input = new DataInputStream(stream);
        int magic = input.readInt();
        int stored, outFloats;
        if (magic == MAGIC_BRM1) {
            stored = 10;
            outFloats = FLOATS;
        } else if (magic == MAGIC_BRM2) {
            stored = FLOATS;
            outFloats = FLOATS;
        } else if (magic == MAGIC_BRM3) {
            stored = FLOATS_UV;
            outFloats = FLOATS_UV;
        } else {
            throw new IOException("Invalid racer mesh");
        }
        int count = Integer.reverseBytes(input.readInt());
        if (count < 3 || count > 60000 || count % 3 != 0) {
            throw new IOException("Invalid racer vertex count");
        }
        float[] data = new float[count * outFloats];
        for (int v = 0; v < count; v++) {
            int base = v * outFloats;
            for (int i = 0; i < stored; i++) {
                float value = Float.intBitsToFloat(Integer.reverseBytes(input.readInt()));
                if (!Float.isFinite(value)) throw new IOException("Non-finite racer vertex");
                data[base + i] = value;
            }
            if (stored == 10) {
                data[base + 11] = .65f;
                data[base + 13] = 1f;
            }
        }
        if (input.read() != -1) throw new IOException("Unexpected racer mesh data");
        return new RawMesh(data, outFloats);
    }

    static BearRacerMesh load(InputStream stream) throws IOException {
        RawMesh raw = loadRaw(stream);
        return new BearRacerMesh(raw.data, raw.floats);
    }

    static final class Builder {
        private float[] data = new float[8192];
        private int size;
        private final int floats;
        private int kind = PAINT;
        private float roughness = .72f, metallic, scale = 1;

        Builder() {
            this(false);
        }

        Builder(boolean withUv) {
            this.floats = withUv ? FLOATS_UV : FLOATS;
        }

        boolean isEmpty() {
            return size == 0;
        }

        void surface(int kind, float roughness, float metallic, float scale) {
            this.kind = kind;
            this.roughness = roughness;
            this.metallic = metallic;
            this.scale = scale;
        }

        private void vertex(float x, float y, float z, float nx, float ny, float nz,
                int color, float glow) {
            vertexUv(x, y, z, nx, ny, nz, color, glow, -1f, -1f);
        }

        void vertexUv(float x, float y, float z, float nx, float ny, float nz,
                int color, float glow, float u, float v) {
            if (size + floats > data.length) data = Arrays.copyOf(data, Math.max(data.length * 2, size + floats));
            data[size++] = x; data[size++] = y; data[size++] = z;
            data[size++] = nx; data[size++] = ny; data[size++] = nz;
            data[size++] = ((color >> 16) & 255) / 255f;
            data[size++] = ((color >> 8) & 255) / 255f;
            data[size++] = (color & 255) / 255f;
            data[size++] = glow;
            data[size++] = kind; data[size++] = roughness;
            data[size++] = metallic; data[size++] = scale;
            if (floats == FLOATS_UV) {
                data[size++] = u;
                data[size++] = v;
            }
        }

        void appendRaw(RawMesh raw, float tx, float ty, float tz, float yawRad,
                float sx, float sy, float sz, float tintR, float tintG, float tintB) {
            if (raw == null || raw.vertexCount == 0) return;
            int needed = raw.vertexCount * floats;
            if (size + needed > data.length) {
                data = Arrays.copyOf(data, Math.max(data.length * 2, size + needed));
            }
            float c = (float) Math.cos(yawRad), s = (float) Math.sin(yawRad);
            float isx = Math.abs(sx) > 1e-5f ? 1f / sx : 1f;
            float isy = Math.abs(sy) > 1e-5f ? 1f / sy : 1f;
            float isz = Math.abs(sz) > 1e-5f ? 1f / sz : 1f;
            float[] src = raw.data;
            int sf = raw.floats;
            for (int v = 0; v < raw.vertexCount; v++) {
                int b = v * sf;
                float lx = src[b] * sx, ly = src[b + 1] * sy, lz = src[b + 2] * sz;
                float wx = lx * c + lz * s + tx;
                float wy = ly + ty;
                float wz = -lx * s + lz * c + tz;
                float lnx = src[b + 3] * isx, lny = src[b + 4] * isy, lnz = src[b + 5] * isz;
                float wnx = lnx * c + lnz * s;
                float wny = lny;
                float wnz = -lnx * s + lnz * c;
                float nlen = (float) Math.sqrt(wnx * wnx + wny * wny + wnz * wnz);
                if (nlen > 1e-5f) { wnx /= nlen; wny /= nlen; wnz /= nlen; }
                data[size++] = wx; data[size++] = wy; data[size++] = wz;
                data[size++] = wnx; data[size++] = wny; data[size++] = wnz;
                data[size++] = Math.min(1f, src[b + 6] * tintR);
                data[size++] = Math.min(1f, src[b + 7] * tintG);
                data[size++] = Math.min(1f, src[b + 8] * tintB);
                data[size++] = src[b + 9];
                data[size++] = src[b + 10];
                data[size++] = src[b + 11];
                data[size++] = src[b + 12];
                data[size++] = src[b + 13];
                if (floats == FLOATS_UV) {
                    data[size++] = sf == FLOATS_UV ? src[b + 14] : -1f;
                    data[size++] = sf == FLOATS_UV ? src[b + 15] : -1f;
                }
            }
        }

        void triangle(float ax, float ay, float az, float bx, float by, float bz,
                float cx, float cy, float cz, int color, float glow) {
            float ux = bx - ax, uy = by - ay, uz = bz - az;
            float vx = cx - ax, vy = cy - ay, vz = cz - az;
            float nx = uy * vz - uz * vy, ny = uz * vx - ux * vz, nz = ux * vy - uy * vx;
            float length = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
            if (length < .00001f) return;
            nx /= length; ny /= length; nz /= length;
            vertex(ax, ay, az, nx, ny, nz, color, glow);
            vertex(bx, by, bz, nx, ny, nz, color, glow);
            vertex(cx, cy, cz, nx, ny, nz, color, glow);
        }

        void quad(float ax, float ay, float az, float bx, float by, float bz,
                float cx, float cy, float cz, float dx, float dy, float dz,
                int color, float glow) {
            triangle(ax, ay, az, bx, by, bz, cx, cy, cz, color, glow);
            triangle(ax, ay, az, cx, cy, cz, dx, dy, dz, color, glow);
        }

        void quadShaded(float ax, float ay, float az, int ca,
                float bx, float by, float bz, int cb,
                float cx, float cy, float cz, int cc,
                float dx, float dy, float dz, int cd, float glow) {
            float ux = bx - ax, uy = by - ay, uz = bz - az;
            float vx = cx - ax, vy = cy - ay, vz = cz - az;
            float nx = uy * vz - uz * vy, ny = uz * vx - ux * vz, nz = ux * vy - uy * vx;
            float length = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
            if (length < .00001f) return;
            nx /= length; ny /= length; nz /= length;
            vertex(ax, ay, az, nx, ny, nz, ca, glow);
            vertex(bx, by, bz, nx, ny, nz, cb, glow);
            vertex(cx, cy, cz, nx, ny, nz, cc, glow);
            vertex(ax, ay, az, nx, ny, nz, ca, glow);
            vertex(cx, cy, cz, nx, ny, nz, cc, glow);
            vertex(dx, dy, dz, nx, ny, nz, cd, glow);
        }

        static int shade(int color, float factor) {
            int r = Math.min(255, Math.max(0, Math.round(((color >> 16) & 255) * factor)));
            int g = Math.min(255, Math.max(0, Math.round(((color >> 8) & 255) * factor)));
            int b = Math.min(255, Math.max(0, Math.round((color & 255) * factor)));
            return (color & 0xff000000) | (r << 16) | (g << 8) | b;
        }

        void box(float x, float y, float z, float w, float h, float d, int c) {
            boxAO(x, y, z, w, h, d, c, c);
        }

        void boxAO(float x, float y, float z, float w, float h, float d, int bottom, int topColor) {
            float a = x - w / 2, b = x + w / 2, top = y + h;
            float near = z - d / 2, far = z + d / 2;
            quadShaded(a,y,near,bottom, a,top,near,topColor, b,top,near,topColor, b,y,near,bottom, 0);
            quadShaded(b,y,far,bottom, b,top,far,topColor, a,top,far,topColor, a,y,far,bottom, 0);
            quadShaded(a,y,far,bottom, a,top,far,topColor, a,top,near,topColor, a,y,near,bottom, 0);
            quadShaded(b,y,near,bottom, b,top,near,topColor, b,top,far,topColor, b,y,far,bottom, 0);
            quad(a,top,near, a,top,far, b,top,far, b,top,near, topColor,0);
            quad(a,y,far, a,y,near, b,y,near, b,y,far, bottom,0);
        }

        void cone(float x, float y, float z, float radius, float height, int color,
                int sides) {
            coneSmooth(x, y, z, radius, height, color, color, sides);
        }

        void coneSmooth(float x, float y, float z, float radius, float height,
                int bottomColor, int topColor, int sides) {
            frustumSmooth(x, y, z, radius, .001f, height, bottomColor, topColor, sides);
        }

        void pyramid(float x, float y, float z, float radius, float height,
                int bottomColor, int topColor) {
            for (int i = 0; i < 4; i++) {
                double a = i * Math.PI * .5 + Math.PI * .25;
                double b = (i + 1) * Math.PI * .5 + Math.PI * .25;
                float ax = x + (float) Math.cos(a) * radius;
                float az = z + (float) Math.sin(a) * radius;
                float bx = x + (float) Math.cos(b) * radius;
                float bz = z + (float) Math.sin(b) * radius;
                float ux = bx - ax, uy = 0f, uz = bz - az;
                float vx = x - ax, vy = height, vz = z - az;
                float nx = uy * vz - uz * vy, ny = uz * vx - ux * vz, nz = ux * vy - uy * vx;
                float len = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
                if (len > 1e-5f) {
                    nx /= len; ny /= len; nz /= len;
                    vertex(ax, y, az, nx, ny, nz, bottomColor, 0);
                    vertex(x, y + height, z, nx, ny, nz, topColor, 0);
                    vertex(bx, y, bz, nx, ny, nz, bottomColor, 0);
                }
                triangle(x, y, z, ax, y, az, bx, y, bz, bottomColor, 0);
            }
        }

        void lightPool(float x, float y, float z, float rx, float rz, int color, int sides) {
            int prevKind = this.kind;
            float prevRough = this.roughness, prevMetal = this.metallic, prevScale = this.scale;
            surface(LIGHTPOOL, 1f, 0f, 1f);
            for (int i = 0; i < sides; i++) {
                double a = i * Math.PI * 2 / sides, b = (i + 1) * Math.PI * 2 / sides;
                vertex(x, y, z, 0, 1, 0, color, 1f);
                vertex(x + (float) Math.cos(b) * rx, y, z + (float) Math.sin(b) * rz, 0, 1, 0, color, 0f);
                vertex(x + (float) Math.cos(a) * rx, y, z + (float) Math.sin(a) * rz, 0, 1, 0, color, 0f);
            }
            surface(prevKind, prevRough, prevMetal, prevScale);
        }

        void frustum(float x,float y,float z,float bottom,float top,float height,
                int color,int sides) {
            frustumSmooth(x, y, z, bottom, top, height, color, color, sides);
        }

        void frustumSmooth(float x, float y, float z, float bottom, float top, float height,
                int bottomColor, int topColor, int sides) {
            float slopeLen = (float) Math.hypot(height, bottom - top);
            float ny = slopeLen > 1e-5f ? (bottom - top) / slopeLen : 0f;
            float nr = slopeLen > 1e-5f ? height / slopeLen : 1f;
            for (int i = 0; i < sides; i++) {
                double a = i * Math.PI * 2 / sides, b = (i + 1) * Math.PI * 2 / sides;
                float ca = (float) Math.cos(a), sa = (float) Math.sin(a);
                float cb = (float) Math.cos(b), sb = (float) Math.sin(b);
                float nax = ca * nr, naz = sa * nr;
                float nbx = cb * nr, nbz = sb * nr;
                vertex(x + ca * bottom, y, z + sa * bottom, nax, ny, naz, bottomColor, 0);
                vertex(x + ca * top, y + height, z + sa * top, nax, ny, naz, topColor, 0);
                vertex(x + cb * top, y + height, z + sb * top, nbx, ny, nbz, topColor, 0);
                vertex(x + ca * bottom, y, z + sa * bottom, nax, ny, naz, bottomColor, 0);
                vertex(x + cb * top, y + height, z + sb * top, nbx, ny, nbz, topColor, 0);
                vertex(x + cb * bottom, y, z + sb * bottom, nbx, ny, nbz, bottomColor, 0);
                triangle(x, y, z, x + ca * bottom, y, z + sa * bottom,
                        x + cb * bottom, y, z + sb * bottom, bottomColor, 0);
                if (top > .005f) {
                    triangle(x, y + height, z, x + cb * top, y + height, z + sb * top,
                            x + ca * top, y + height, z + sa * top, topColor, 0);
                }
            }
        }

        void ellipsoid(float x,float y,float z,float rx,float ry,float rz,
                int color,int sides,int rings) {
            for(int j=0;j<rings;j++) for(int i=0;i<sides;i++) {
                sphereVertex(x,y,z,rx,ry,rz,i,j,sides,rings,color);
                sphereVertex(x,y,z,rx,ry,rz,i+1,j,sides,rings,color);
                sphereVertex(x,y,z,rx,ry,rz,i+1,j+1,sides,rings,color);
                sphereVertex(x,y,z,rx,ry,rz,i,j,sides,rings,color);
                sphereVertex(x,y,z,rx,ry,rz,i+1,j+1,sides,rings,color);
                sphereVertex(x,y,z,rx,ry,rz,i,j+1,sides,rings,color);
            }
        }

        private void sphereVertex(float x,float y,float z,float rx,float ry,float rz,
                int i,int j,int sides,int rings,int color) {
            double a=i*Math.PI*2/sides, b=j*Math.PI/rings-Math.PI/2;
            float dx=(float)(Math.cos(a)*Math.cos(b)),dy=(float)Math.sin(b);
            float dz=(float)(Math.sin(a)*Math.cos(b));
            float nx=dx/rx,ny=dy/ry,nz=dz/rz;
            float length=(float)Math.sqrt(nx*nx+ny*ny+nz*nz);
            vertex(x+dx*rx,y+dy*ry,z+dz*rz,nx/length,ny/length,nz/length,color,0);
        }

        void beam(float ax, float ay, float az, float bx, float by, float bz,
                float width, int color) {
            tube(ax, ay, az, bx, by, bz, width, color, 6);
        }

        void tube(float ax, float ay, float az, float bx, float by, float bz,
                float radius, int color, int sides) {
            float dx = bx - ax, dy = by - ay, dz = bz - az;
            float len = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (len < 1e-5f) return;
            dx /= len; dy /= len; dz /= len;
            // Build an orthonormal frame around the segment axis.
            float rx = Math.abs(dy) < .9f ? 0f : 1f;
            float ry = Math.abs(dy) < .9f ? 1f : 0f;
            float rz = 0f;
            float tx = ry * dz - rz * dy, ty = rz * dx - rx * dz, tz = rx * dy - ry * dx;
            float tl = (float) Math.sqrt(tx * tx + ty * ty + tz * tz);
            if (tl < 1e-5f) return;
            tx /= tl; ty /= tl; tz /= tl;
            float ux = dy * tz - dz * ty, uy = dz * tx - dx * tz, uz = dx * ty - dy * tx;
            for (int i = 0; i < sides; i++) {
                double a = i * Math.PI * 2 / sides, b = (i + 1) * Math.PI * 2 / sides;
                float ca = (float) Math.cos(a), sa = (float) Math.sin(a);
                float cb = (float) Math.cos(b), sb = (float) Math.sin(b);
                float nax = tx * ca + ux * sa, nay = ty * ca + uy * sa, naz = tz * ca + uz * sa;
                float nbx = tx * cb + ux * sb, nby = ty * cb + uy * sb, nbz = tz * cb + uz * sb;
                float pax = ax + nax * radius, pay = ay + nay * radius, paz = az + naz * radius;
                float pbx = ax + nbx * radius, pby = ay + nby * radius, pbz = az + nbz * radius;
                float qax = bx + nax * radius, qay = by + nay * radius, qaz = bz + naz * radius;
                float qbx = bx + nbx * radius, qby = by + nby * radius, qbz = bz + nbz * radius;
                vertex(pax, pay, paz, nax, nay, naz, color, 0);
                vertex(qax, qay, qaz, nax, nay, naz, color, 0);
                vertex(qbx, qby, qbz, nbx, nby, nbz, color, 0);
                vertex(pax, pay, paz, nax, nay, naz, color, 0);
                vertex(qbx, qby, qbz, nbx, nby, nbz, color, 0);
                vertex(pbx, pby, pbz, nbx, nby, nbz, color, 0);
            }
        }

        float[] array() { return Arrays.copyOf(data, size); }
        BearRacerMesh upload() { return new BearRacerMesh(array(), floats); }
    }
}
