package dev.heliosares.auxprotect.database;

import dev.heliosares.auxprotect.adapters.message.ClickEvent;
import dev.heliosares.auxprotect.adapters.message.GenericBuilder;
import dev.heliosares.auxprotect.adapters.message.GenericTextColor;
import dev.heliosares.auxprotect.adapters.message.HoverEvent;
import dev.heliosares.auxprotect.adapters.sender.SenderAdapter;
import dev.heliosares.auxprotect.api.AuxProtectAPI;
import dev.heliosares.auxprotect.core.APPermission;
import dev.heliosares.auxprotect.core.ActivityRecord;
import dev.heliosares.auxprotect.core.IAuxProtect;
import dev.heliosares.auxprotect.core.Language;
import dev.heliosares.auxprotect.exceptions.BusyException;
import dev.heliosares.auxprotect.utils.TimeUtil;
import lombok.Getter;
import lombok.Setter;

import java.sql.SQLException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Locale;
import java.util.TimeZone;

public class DbEntry {

    protected SQLManager getSql() {
        return sql;
    }

    void setSql(SQLManager sql) {
        this.sql = sql;
    }

    public void deResolveUIDs() {
        uid = -1;
        target_id = -1;
    }

    protected SQLManager sql;
    @Getter
    protected final String world;
    @Getter
    protected final int x, y, z, pitch, yaw;
    @Getter
    protected final EntryAction action;
    protected final boolean state;
    @Getter
    private final long snowflake;
    @Setter
    @Getter
    protected String data;
    protected String userLabel;
    protected String user;
    protected int uid;

    protected String targetLabel;
    protected String target;
    protected int target_id;

    private long blobid = -1;
    @Setter
    private byte[] blob;
    private transient QueueWriter.State writeState;

    DbEntry(String userLabel, EntryAction action, boolean state, String world, int x, int y, int z, int pitch,
            int yaw, String targetLabel, String data, SQLManager sql) {
        this.snowflake = Snowflake.getNextSnowflake();
        this.userLabel = userLabel;
        this.action = action;
        this.state = state;
        this.world = world;
        this.x = x;
        this.y = y;
        this.z = z;
        this.pitch = pitch;
        this.yaw = yaw;
        this.targetLabel = targetLabel;
        this.data = data;
        this.sql = sql;
    }

    /**
     *
     */
    public DbEntry(String userLabel, EntryAction action, boolean state, String targetLabel, String data) {
        this(userLabel, action, state, null, 0, 0, 0, 0, 0, targetLabel, data, SQLManager.getInstance());
    }

    protected DbEntry(long snowflake, int uid, EntryAction action, boolean state, String world, int x, int y, int z,
                      int pitch, int yaw, String target, int target_id, String data, SQLManager sql) {
        this.snowflake = snowflake;
        this.uid = uid;
        this.action = action;
        this.state = state;
        this.world = world;
        this.x = x;
        this.y = y;
        this.z = z;
        this.pitch = pitch;
        this.yaw = yaw;
        this.targetLabel = target;
        this.target_id = target_id;
        this.data = data;
        this.sql = sql;
    }

    /**
     * What earlier failed writes left on this entry while it waits in the queue.
     */
    QueueWriter.State writeState() {
        if (writeState == null) writeState = new QueueWriter.State();
        return writeState;
    }

    public long getTime() {
        return snowflake / Snowflake.COUNTER_FACTOR;
    }

    public long getCounter() {
        return snowflake % Snowflake.COUNTER_FACTOR;
    }

    public boolean getState() {
        return state;
    }

    public int getUid() throws SQLException, BusyException {
        try {
            if (uid > 0) {
                return uid;
            }
            return uid = sql.getUserManager().getUID(getUserUUID(), true);
        } catch (dev.kshl.kshlib.exceptions.BusyException e) {
            throw BusyException.wrap(e);
        }
    }

    public String getUser() throws SQLException, BusyException {
        try {
            return getUser(true);
        } catch (dev.kshl.kshlib.exceptions.BusyException e) {
            throw BusyException.wrap(e);
        }
    }

    public String getUser(boolean resolve) throws SQLException, BusyException {
        try {
            if (user != null || !resolve) return user;

            if (!getUserUUID().startsWith("$") || getUserUUID().length() != 37) {
                return user = getUserUUID();
            }
            user = sql.getUserManager().getUsernameFromUID(getUid());
            if (user == null) {
                user = getUserUUID();
            }
            return user;
        } catch (dev.kshl.kshlib.exceptions.BusyException e) {
            throw BusyException.wrap(e);
        }
    }

    public int getTargetId() throws SQLException, BusyException {
        try {
            if (action.getTable().hasStringTarget()) {
                return -1;
            }
            if (target_id > 0) {
                return target_id;
            }
            return target_id = sql.getUserManager().getUID(getTargetUUID(), true);
        } catch (dev.kshl.kshlib.exceptions.BusyException e) {
            throw BusyException.wrap(e);
        }
    }

    public String getTarget() throws SQLException, BusyException {
        try {
            return getTarget(true);
        } catch (dev.kshl.kshlib.exceptions.BusyException e) {
            throw BusyException.wrap(e);
        }
    }

    public String getTarget(boolean resolve) throws SQLException, BusyException {
        try {
            if (target != null || !resolve) return target;

            if (action.getTable().hasStringTarget() || !getTargetUUID().startsWith("$") || getTargetUUID().length() != 37) {
                return target = getTargetUUID();
            }
            target = sql.getUserManager().getUsernameFromUID(getTargetId());
            if (target == null) {
                target = getTargetUUID();
            }
            return target;
        } catch (dev.kshl.kshlib.exceptions.BusyException e) {
            throw BusyException.wrap(e);
        }
    }

    public String getTargetUUID() throws SQLException, BusyException {
        try {
            if (targetLabel != null) {
                return targetLabel;
            }
            if (target_id > 0) {
                targetLabel = sql.getUserManager().getUUIDFromUID(target_id);
            } else if (target_id == 0) {
                return targetLabel = "";
            }
            if (targetLabel == null) {
                targetLabel = "#null";
            }
            return targetLabel;
        } catch (dev.kshl.kshlib.exceptions.BusyException e) {
            throw BusyException.wrap(e);
        }
    }

    public String getUserUUID() throws SQLException, BusyException {
        try {
            if (userLabel != null) {
                return userLabel;
            }
            if (uid > 0) {
                userLabel = sql.getUserManager().getUUIDFromUID(uid);
            } else if (uid == 0) {
                return userLabel = "";
            }
            if (userLabel == null) {
                userLabel = "#null";
            }
            return userLabel;
        } catch (dev.kshl.kshlib.exceptions.BusyException e) {
            throw BusyException.wrap(e);
        }
    }

    public double getBoxDistance(DbEntry entry) {
        if (!entry.getWorld().equals(getWorld())) {
            return -1;
        }
        return Math.max(Math.max(Math.abs(entry.getX() - getX()), Math.abs(entry.getY() - getY())), Math.abs(entry.getZ() - getZ()));
    }

    public double getDistance(DbEntry entry) {
        return Math.sqrt(getDistanceSq(entry));
    }

    public double getDistanceSq(DbEntry entry) {
        return Math.pow(getX() - entry.getX(), 2) + Math.pow(getY() - entry.getY(), 2) + Math.pow(getZ() - entry.getZ(), 2);
    }

    public byte[] getBlob() throws SQLException, BusyException {
        try {
            if (blob == null) blob = sql.getBlob(this);
            return blob;
        } catch (dev.kshl.kshlib.exceptions.BusyException e) {
            throw BusyException.wrap(e);
        }
    }

    public boolean hasBlob() {
        return blob != null || blobid >= 0;
    }

    public long getBlobID() {
        return blobid;
    }

    protected void setBlobID(long blobid) {
        this.blobid = blobid;
    }

    @Override
    public String toString() {
        String out;
        try {
            out = String.format("%s %s(%d) %s ", getUser(), getAction().getText(getState()),
                    getAction().getId(getState()), getTarget());
        } catch (SQLException | BusyException e) {
            out = "ERROR ";
        }
        if (getData() != null && !getData().isEmpty()) {
            String data = getData();
            if (data.length() > 64) {
                data = data.substring(0, 64) + "...";
            }
            out += "(" + data + ")";

        }
        return out;
    }

    public void appendTime(GenericBuilder message, TimeZone timeZone) {
        String msg;
        if (System.currentTimeMillis() - getTime() < 55) {
            msg = Language.L.RESULTS__TIME_NOW.translate();
        } else {
            msg = Language.L.RESULTS__TIME.translate(TimeUtil.millisToString(System.currentTimeMillis() - getTime()));
        }
        message.append(msg).hover(TimeUtil.format(getTime(), TimeUtil.entryTimeFormat, timeZone.toZoneId())
                        + "\n" + Language.L.RESULTS__CLICK_TO_COPY_TIME.translate(getTime()))
                .click(new ClickEvent(ClickEvent.Action.COPY_TO_CLIPBOARD, getTime() + "e"));
    }

    public void appendUser(GenericBuilder message) throws SQLException, BusyException {
        try {
            message.append(GenericTextColor.BLUE + getUser()).hover(Results.clickToCopyHoverEvent)
                    .click(new ClickEvent(ClickEvent.Action.COPY_TO_CLIPBOARD, getUser()));
        } catch (dev.kshl.kshlib.exceptions.BusyException e) {
            throw BusyException.wrap(e);
        }
    }

    public void appendAction(GenericBuilder message) {
        message.append(GenericTextColor.WHITE + getAction().getText(getState()));
    }

    /**
     * Returns true when a session entry's target (the client IP) must be hidden from this sender.
     */
    public static boolean hidesSessionIp(EntryAction action, SenderAdapter<?, ?> sender) {
        return EntryAction.SESSION.equals(action) && sender != null
                && !APPermission.LOOKUP_ACTION.dot(EntryAction.SESSION.toString().toLowerCase(Locale.ROOT)).dot("ip").hasPermission(sender);
    }

    /**
     * Returns the redaction marker appended in place of a session entry's IP, without a leading
     * space: callers that need one add it themselves.
     */
    private static String sessionIpRedaction() {
        return GenericTextColor.COLOR_CHAR + "8[" + GenericTextColor.COLOR_CHAR + "7"
                + Language.L.RESULTS__REDACTED.translate() + GenericTextColor.COLOR_CHAR + "8]";
    }

    public void appendTarget(GenericBuilder message, IAuxProtect plugin, SenderAdapter<?, ?> sender) throws SQLException, BusyException {
        try {
            if (hidesSessionIp(getAction(), sender)) {
                if (!getTarget().isEmpty()) {
                    message.append(sessionIpRedaction());
                }
                return;
            }
            message.append(getTarget(), false)
                    .color(GenericTextColor.BLUE)
                    .hover(Results.clickToCopyHoverEvent)
                    .click(new ClickEvent(ClickEvent.Action.COPY_TO_CLIPBOARD, getTarget()));
        } catch (dev.kshl.kshlib.exceptions.BusyException e) {
            throw BusyException.wrap(e);
        }
    }

    public void appendData(GenericBuilder message, IAuxProtect plugin, SenderAdapter<?, ?> sender) {
        String data = getData();
        if (data != null && !data.isEmpty()) {
            HoverEvent hoverEvent = Results.clickToCopyHoverEvent;
            if (getAction().equals(EntryAction.ACTIVITY)) {
                try {
                    ActivityRecord record = ActivityRecord.parse(data);
                    if (record != null) {
                        message.append(" " + GenericTextColor.GREEN + record.countScore());
                        hoverEvent = HoverEvent.showText(Language.L.RESULTS__CLICK_TO_COPY.translate() + record.getHoverText());
                    }
                } catch (IllegalArgumentException ignored) {
                }
            }
            if (hidesSessionIp(getAction(), sender)) {
                message.append(" " + sessionIpRedaction());
            } else {
                message.append(" [").color(GenericTextColor.GRAY);
                message.append(data, false)
                        .color(GenericTextColor.GRAY)
                        .hover(hoverEvent)
                        .click(new ClickEvent(ClickEvent.Action.COPY_TO_CLIPBOARD, data));
                message.append("]").color(GenericTextColor.GRAY);
            }
        }
        if (getAction().equals(EntryAction.ACTIVITY)) {
            message.append(" " + GenericTextColor.DARK_GRAY + "[" + GenericTextColor.GRAY + "Copy Minute Range" + GenericTextColor.DARK_GRAY + "]");
            ZonedDateTime zonedDateTime = Instant.ofEpochMilli(getTime()).atZone(ZoneId.systemDefault());
            ZonedDateTime start = zonedDateTime.withSecond(0).withNano(0);
            ZonedDateTime end = start.plusMinutes(1).minusNanos(1000000);
            message.event(Results.clickToCopyHoverEvent).event(new ClickEvent(ClickEvent.Action.COPY_TO_CLIPBOARD, start.toInstant().toEpochMilli() + "e-" + end.toInstant().toEpochMilli() + "e"));
        }
    }

    public void appendButtons(GenericBuilder message, SenderAdapter<?, ?> sender, String commandPrefix, int index) throws SQLException, BusyException {
        try {
            if (hasBlob()) {
                if (APPermission.INV.hasPermission(sender)) {
                    message.append(" " + GenericTextColor.COLOR_CHAR + "a[" + Language.L.RESULTS__VIEW + "]")
                            .click(new ClickEvent(ClickEvent.Action.RUN_COMMAND,
                                    String.format(Locale.ROOT, commandPrefix + " inv %d", index)))
                            .hover(Language.L.RESULTS__CLICK_TO_VIEW.translate());
                }
            }
            if (getAction().equals(EntryAction.KILL)) {
                if (APPermission.INV.hasPermission(sender) && !getTarget().startsWith("#")) {
                    message.append(" " + GenericTextColor.COLOR_CHAR + "a[" + Language.L.RESULTS__VIEW_INV + "]")
                            .click(new ClickEvent(ClickEvent.Action.RUN_COMMAND,
                                    String.format(Locale.ROOT, commandPrefix + " l u:%s a:inventory target:death time:%de+-20e",
                                            getTarget(), getTime())))
                            .hover(Language.L.RESULTS__CLICK_TO_VIEW.translate());
                }
            }
        } catch (dev.kshl.kshlib.exceptions.BusyException e) {
            throw BusyException.wrap(e);
        }
    }

    public void appendCoordinates(SenderAdapter<?, ?> senderAdapter, GenericBuilder message) {
        String tpCommand = "/" + AuxProtectAPI.getInstance().getCommandPrefix() + " tp ";

        tpCommand += String.format(Locale.ROOT, "%d.5 %d %d.5 ", getX(), getY(), getZ());

        tpCommand += getWorld();
        if (getAction().getTable().hasLook()) {
            // TODO is this necessary since PosEntry overrides?
            tpCommand += String.format(Locale.ROOT, " %d %d", getPitch(), getYaw());
        }
        message.append("\n" + " ".repeat(17));
        message.append(String.format(GenericTextColor.COLOR_CHAR + "7(x%d/y%d/z%d/%s)", getX(), getY(), getZ(), getWorld()));

        if (senderAdapter == null || APPermission.TP.hasPermission(senderAdapter)) {
            message.click(new ClickEvent(ClickEvent.Action.RUN_COMMAND, tpCommand))
                    .hover(GenericTextColor.COLOR_CHAR + "7" + tpCommand);
        }

        if (getAction().getTable().hasLook()) {
            // TODO is this necessary since PosEntry overrides?
            message.append(String.format(GenericTextColor.COLOR_CHAR + "7 (p%s/y%d)", getPitch(), getYaw()));
        }
    }
}
