package dev.heliosares.auxprotect.velocity.events;

import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.event.ResultedEvent;
import lombok.Getter;
import lombok.Setter;

@Getter
public class APCommandLoggedEvent implements ResultedEvent<ResultedEvent.GenericResult> {
    private final CommandSource commandSource;
    @Setter
    private String command;

    @Setter
    private GenericResult result = GenericResult.allowed();

    public APCommandLoggedEvent(CommandSource commandSource, String command) {
        this.commandSource = commandSource;
        this.command = command;
    }
}
