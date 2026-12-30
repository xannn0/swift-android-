import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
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
}
