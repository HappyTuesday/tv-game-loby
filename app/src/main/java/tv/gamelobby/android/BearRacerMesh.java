package tv.gamelobby.android;

import android.opengl.GLES20;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.Arrays;

/** Small coloured triangle meshes: position, normal, RGB and emissive weight. */
final class BearRacerMesh {
    private final int buffer;
    private final int count;

    BearRacerMesh(float[] vertices) {
        count = vertices.length / 10;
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

    void draw(int position, int normal, int color) {
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, buffer);
        GLES20.glVertexAttribPointer(position, 3, GLES20.GL_FLOAT, false, 40, 0);
        GLES20.glVertexAttribPointer(normal, 3, GLES20.GL_FLOAT, false, 40, 12);
        GLES20.glVertexAttribPointer(color, 4, GLES20.GL_FLOAT, false, 40, 24);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, count);
    }

    void release() {
        GLES20.glDeleteBuffers(1, new int[]{buffer}, 0);
    }

    int bufferId() { return buffer; }

    static BearRacerMesh load(InputStream stream) throws IOException {
        DataInputStream input = new DataInputStream(stream);
        if (input.readInt() != 0x42524d31) throw new IOException("Invalid racer mesh");
        int count = Integer.reverseBytes(input.readInt());
        if (count < 3 || count > 60000 || count % 3 != 0) {
            throw new IOException("Invalid racer vertex count");
        }
        float[] data = new float[count * 10];
        for (int i = 0; i < data.length; i++) {
            data[i] = Float.intBitsToFloat(Integer.reverseBytes(input.readInt()));
            if (!Float.isFinite(data[i])) throw new IOException("Non-finite racer vertex");
        }
        if (input.read() != -1) throw new IOException("Unexpected racer mesh data");
        return new BearRacerMesh(data);
    }

    static final class Builder {
        private float[] data = new float[8192];
        private int size;

        private void vertex(float x, float y, float z, float nx, float ny, float nz,
                int color, float glow) {
            if (size + 10 > data.length) data = Arrays.copyOf(data, data.length * 2);
            data[size++] = x; data[size++] = y; data[size++] = z;
            data[size++] = nx; data[size++] = ny; data[size++] = nz;
            data[size++] = ((color >> 16) & 255) / 255f;
            data[size++] = ((color >> 8) & 255) / 255f;
            data[size++] = (color & 255) / 255f;
            data[size++] = glow;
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

        void box(float x, float y, float z, float w, float h, float d, int c) {
            float a = x - w / 2, b = x + w / 2, top = y + h;
            float near = z - d / 2, far = z + d / 2;
            quad(a,y,near, a,top,near, b,top,near, b,y,near, c,0);
            quad(b,y,far, b,top,far, a,top,far, a,y,far, c,0);
            quad(a,y,far, a,top,far, a,top,near, a,y,near, c,0);
            quad(b,y,near, b,top,near, b,top,far, b,y,far, c,0);
            quad(a,top,near, a,top,far, b,top,far, b,top,near, c,0);
            quad(a,y,far, a,y,near, b,y,near, b,y,far, c,0);
        }

        void cone(float x, float y, float z, float radius, float height, int color,
                int sides) {
            for (int i = 0; i < sides; i++) {
                double a = i * Math.PI * 2 / sides, b = (i + 1) * Math.PI * 2 / sides;
                float ax = x + (float) Math.cos(a) * radius;
                float az = z + (float) Math.sin(a) * radius;
                float bx = x + (float) Math.cos(b) * radius;
                float bz = z + (float) Math.sin(b) * radius;
                triangle(ax,y,az, x,y+height,z, bx,y,bz, color,0);
                triangle(x,y,z, ax,y,az, bx,y,bz, color,0);
            }
        }

        void beam(float ax, float ay, float az, float bx, float by, float bz,
                float width, int color) {
            // Crossing ribbons have volume from every camera direction.
            quad(ax-width,ay,az, bx-width,by,bz, bx+width,by,bz,
                    ax+width,ay,az, color,0);
            quad(ax,ay-width,az, bx,by-width,bz, bx,by+width,bz,
                    ax,ay+width,az, color,0);
        }

        float[] array() { return Arrays.copyOf(data, size); }
        BearRacerMesh upload() { return new BearRacerMesh(array()); }
    }
}
