package jpmod.checkmarks;

import java.awt.EventQueue;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

/**
 * Entry point used instead of the app's own launcher. Runs the original main
 * first (it sets Java2D properties before AWT starts), then installs the
 * checkmark overlay on the event thread.
 */
public final class Launcher {
    private Launcher() {}

    public static void main(String[] args) throws Throwable {
        Method main = Class.forName("satisfactory.modeler.gui.Modeler").getMethod("main", String[].class);
        try {
            main.invoke(null, (Object) args);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
        try {
            EventQueue.invokeLater(Checkmarks::install);
        } catch (Throwable t) {
            Checkmarks.log("install scheduling failed", t);
        }
    }
}
