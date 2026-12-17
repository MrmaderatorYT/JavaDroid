package javax.swing;

import java.awt.Component;

public class JOptionPane {
    public static final int PLAIN_MESSAGE = -1;
    public static final int ERROR_MESSAGE = 0;
    public static final int INFORMATION_MESSAGE = 1;
    public static final int WARNING_MESSAGE = 2;
    public static final int QUESTION_MESSAGE = 3;

    public static void showMessageDialog(Component parentComponent, Object message) {
        showMessageDialog(parentComponent, message, "Message", INFORMATION_MESSAGE);
    }

    public static void showMessageDialog(Component parentComponent, Object message, String title, int messageType) {
        System.out.println("[" + (title != null ? title : "Dialog") + "]: " + message);
    }

    public static String showInputDialog(Object message) {
        System.out.println("[Input Prompt]: " + message);
        return "";
    }
}
