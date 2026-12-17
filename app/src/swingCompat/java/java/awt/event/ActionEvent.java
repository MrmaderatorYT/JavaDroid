package java.awt.event;

import java.util.EventObject;

public class ActionEvent extends EventObject {
    private final String actionCommand;

    public ActionEvent(Object source, int id, String command) {
        super(source);
        this.actionCommand = command;
    }

    public String getActionCommand() {
        return actionCommand;
    }
}
