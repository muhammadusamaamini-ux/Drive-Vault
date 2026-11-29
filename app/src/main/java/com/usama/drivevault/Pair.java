package com.usama.drivevault;

/** One "phone folder → Drive folder" link. */
final class Pair {
    static final int KEEP = 0;          // keep files on the phone after upload
    static final int DELETE_AFTER = 1;  // delete from the phone once safely on Drive

    long id;
    String name = "";
    String localUri;     // Android folder permission (tree URI)
    String localPath = "";
    String driveId;
    String drivePath = "";
    int mode = KEEP;
    boolean subfolders = true;
    int schedule = -1;   // minute of the day for the daily sync, -1 = off
    boolean enabled = true;
    long lastSync;
    String lastResult = "";

    String scheduleText() {
        if (schedule < 0) return "No daily sync";
        return "Daily at " + Ui.time(schedule);
    }
}
