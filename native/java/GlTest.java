import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;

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
        GLFW.glfwSwapInterval(0);
        long start = System.nanoTime(), last = start;
        int frames = 0, lastFrames = 0;
        while (System.nanoTime() - start < 5_000_000_000L) {
            float t = (System.nanoTime() - start) / 5e9f;
            GL11.glClearColor(0.08f, 0.2f + 0.5f * t, 1.0f - 0.6f * t, 1f);
            GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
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
}
