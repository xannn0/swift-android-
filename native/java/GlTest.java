import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import java.nio.ByteBuffer;
import org.lwjgl.system.MemoryUtil;
import java.nio.FloatBuffer;

/**
 * Swift's window test. Opens a GLFW window through the Android bridge, prints what OpenGL reports,
 * clears the screen to a changing colour for about 5 seconds and prints the frame rate it reached.
 * This measures window + OpenGL + swap only (no Minecraft), so it shows the ceiling of the graphics path.
 */
public class GlTest {
    public static void main(String[] args) throws Exception {
        int w = Integer.getInteger("glfwstub.windowWidth", 1280), h = Integer.getInteger("glfwstub.windowHeight", 720);
        System.out.println("GlTest: starting, window " + w + "x" + h);
        if (!GLFW.glfwInit()) { System.out.println("FAIL glfwInit returned false"); return; }
        System.out.println("OK   glfwInit");
        long win = GLFW.glfwCreateWindow(w, h, "Swift", 0L, 0L);
        if (win == 0L) { System.out.println("FAIL glfwCreateWindow returned 0"); return; }
        System.out.println("OK   glfwCreateWindow");
        GLFW.glfwMakeContextCurrent(win);
        GL.createCapabilities();
        System.out.println("OK   OpenGL " + GL11.glGetString(GL11.GL_VERSION));
        System.out.println("     " + GL11.glGetString(GL11.GL_RENDERER));
        var caps = GL.getCapabilities();
        System.out.println("     GLSL " + GL20.glGetString(GL20.GL_SHADING_LANGUAGE_VERSION) + ", GL 3.0: " + caps.OpenGL30 + ", 3.2: " + caps.OpenGL32 + ", 4.0: " + caps.OpenGL40);
        // What Minecraft 1.17+ needs: a "#version 150" shader and a vertex array object. Draw a triangle with them.
        int prog = 0, vao = 0;
        try {
            int vs = shader(GL20.GL_VERTEX_SHADER, "#version 150\nin vec2 p; void main(){ gl_Position = vec4(p, 0.0, 1.0); }");
            int fs = shader(GL20.GL_FRAGMENT_SHADER, "#version 150\nout vec4 c; void main(){ c = vec4(1.0, 0.85, 0.1, 1.0); }");
            prog = GL20.glCreateProgram(); GL20.glAttachShader(prog, vs); GL20.glAttachShader(prog, fs); GL20.glBindAttribLocation(prog, 0, "p"); GL20.glLinkProgram(prog);
            if (GL20.glGetProgrami(prog, GL20.GL_LINK_STATUS) == 0) throw new RuntimeException("link: " + GL20.glGetProgramInfoLog(prog));
            vao = GL30.glGenVertexArrays(); GL30.glBindVertexArray(vao);
            int vbo = GL15.glGenBuffers(); GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
            FloatBuffer fb = MemoryUtil.memAllocFloat(6); fb.put(new float[]{-0.5f, -0.5f, 0.5f, -0.5f, 0f, 0.6f}).flip();
            GL15.glBufferData(GL15.GL_ARRAY_BUFFER, fb, GL15.GL_STATIC_DRAW);
            GL20.glVertexAttribPointer(0, 2, GL11.GL_FLOAT, false, 0, 0L); GL20.glEnableVertexAttribArray(0);
            System.out.println("OK   #version 150 shaders compile and link; triangle ready (a yellow triangle should show)");
        } catch (Throwable t) { prog = 0; System.out.println("FAIL #version 150 shader/VAO path: " + t); }
        try { textureTests(w, h); } catch (Throwable t) { System.out.println("FAIL texture tests crashed: " + t); }
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
        GLFW.glfwSwapInterval(0);
        long start = System.nanoTime(), last = start;
        int frames = 0, lastFrames = 0;
        while (System.nanoTime() - start < 5_000_000_000L) {
            float t = (System.nanoTime() - start) / 5e9f;
            GL11.glClearColor(0.08f, 0.2f + 0.5f * t, 1.0f - 0.6f * t, 1f);
            GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
            if (prog != 0) { GL20.glUseProgram(prog); GL30.glBindVertexArray(vao); GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3); }
            GLFW.glfwSwapBuffers(win);
            GLFW.glfwPollEvents();
            frames++;
            long now = System.nanoTime();
            if (now - last >= 1_000_000_000L) {
                System.out.println("     " + (frames - lastFrames) + " frames in the last second");
                last = now; lastFrames = frames;
            }
        }
        double secs = (System.nanoTime() - start) / 1e9;
        System.out.printf("OK   drew %d frames in %.1f s = %.0f FPS average%n", frames, secs, frames / secs);
        GLFW.glfwTerminate();
        System.out.println("GlTest: done");
    }

    static int shader(int type, String src) {
        int s = GL20.glCreateShader(type); GL20.glShaderSource(s, src); GL20.glCompileShader(s);
        if (GL20.glGetShaderi(s, GL20.GL_COMPILE_STATUS) == 0) throw new RuntimeException("compile: " + GL20.glGetShaderInfoLog(s));
        return s;
    }

    /** What Minecraft's menus rely on: textures uploaded with sub-images and row length, sampling them, and framebuffer targets. */
    static void textureTests(int w, int h) {
        int vs = shader(GL20.GL_VERTEX_SHADER, "#version 150\nin vec2 p; out vec2 uv; void main(){ uv = p * 0.5 + 0.5; gl_Position = vec4(p, 0.0, 1.0); }");
        int fs = shader(GL20.GL_FRAGMENT_SHADER, "#version 150\nuniform sampler2D tex; in vec2 uv; out vec4 c; void main(){ c = texture(tex, uv); }");
        int prog = GL20.glCreateProgram(); GL20.glAttachShader(prog, vs); GL20.glAttachShader(prog, fs); GL20.glBindAttribLocation(prog, 0, "p"); GL20.glLinkProgram(prog);
        if (GL20.glGetProgrami(prog, GL20.GL_LINK_STATUS) == 0) { System.out.println("FAIL texture shader link: " + GL20.glGetProgramInfoLog(prog)); return; }
        int vao = GL30.glGenVertexArrays(); GL30.glBindVertexArray(vao);
        int vbo = GL15.glGenBuffers(); GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
        FloatBuffer fb = MemoryUtil.memAllocFloat(12); fb.put(new float[]{-1,-1, 1,-1, 1,1, -1,-1, 1,1, -1,1}).flip();
        GL15.glBufferData(GL15.GL_ARRAY_BUFFER, fb, GL15.GL_STATIC_DRAW);
        GL20.glVertexAttribPointer(0, 2, GL11.GL_FLOAT, false, 0, 0L); GL20.glEnableVertexAttribArray(0);
        GL20.glUseProgram(prog); GL20.glUniform1i(GL20.glGetUniformLocation(prog, "tex"), 0);

        // 1. A 2x2 texture made like Minecraft makes one: allocate empty, then upload with a row length.
        int tex = GL11.glGenTextures(); GL11.glBindTexture(GL11.GL_TEXTURE_2D, tex);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, 0x812F); GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, 0x812F);
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, 2, 2, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
        ByteBuffer px = MemoryUtil.memAlloc(16);
        px.put(new byte[]{(byte)255,0,0,(byte)255,  0,(byte)255,0,(byte)255,  0,0,(byte)255,(byte)255,  (byte)255,(byte)255,(byte)255,(byte)255}).flip();
        GL11.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH, 2); GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_PIXELS, 0); GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_ROWS, 0); GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 4);
        GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, 2, 2, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, px);
        GL11.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH, 0);
        GL11.glViewport(0, 0, w, h); GL11.glClearColor(0, 0, 0, 0); GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 6);
        report("texture upload + sample", new String[]{"ff0000", "00ff00", "0000ff", "ffffff"}, w / 4, h / 4, 3 * w / 4, h / 4, w / 4, 3 * h / 4, 3 * w / 4, 3 * h / 4);

        // 2. Draw into a framebuffer texture, then sample that texture to the screen (how the game's frame reaches the display).
        int fboTex = GL11.glGenTextures(); GL11.glBindTexture(GL11.GL_TEXTURE_2D, fboTex);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST); GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, 64, 64, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
        int fbo = GL30.glGenFramebuffers(); GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo);
        GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, fboTex, 0);
        int st = GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER);
        System.out.println((st == GL30.GL_FRAMEBUFFER_COMPLETE ? "OK   " : "FAIL ") + "framebuffer status 0x" + Integer.toHexString(st));
        GL11.glViewport(0, 0, 64, 64); GL11.glClearColor(0f, 1f, 0f, 1f); GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0); GL11.glViewport(0, 0, w, h); GL11.glClearColor(0, 0, 0, 0); GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, fboTex); GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 6);
        report("framebuffer texture sampled to screen", new String[]{"00ff00"}, w / 2, h / 2);

        // 3. Copy a framebuffer to the screen directly.
        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, fbo); GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, 0);
        GL11.glClearColor(0, 0, 0, 0); GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
        GL30.glBlitFramebuffer(0, 0, 64, 64, 0, 0, w, h, GL11.GL_COLOR_BUFFER_BIT, GL11.GL_NEAREST);
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
        report("framebuffer blit to screen", new String[]{"00ff00"}, w / 2, h / 2);
    }

    static void report(String what, String[] expected, int... xy) {
        StringBuilder got = new StringBuilder(); boolean ok = true;
        ByteBuffer one = MemoryUtil.memAlloc(4);
        for (int i = 0; i < expected.length; i++) {
            GL11.glReadPixels(xy[2 * i], xy[2 * i + 1], 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, one);
            String c = String.format("%02x%02x%02x", one.get(0) & 255, one.get(1) & 255, one.get(2) & 255);
            got.append(c).append(' '); if (!c.equals(expected[i])) ok = false;
        }
        MemoryUtil.memFree(one);
        System.out.println((ok ? "OK   " : "FAIL ") + what + ": got " + got + "expected " + String.join(" ", expected));
    }
}
