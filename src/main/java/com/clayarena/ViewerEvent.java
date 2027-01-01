package com.clayarena;

/**
 * One normalized TikTok interaction, as the bridge forwards it (or as /arena like|gift|chat fakes it).
 * {@code count}: likes in this event (already incremental) or gift quantity. {@code image}: the gift's picture
 * (https link from TikTok), shown on the arena TVs; null when unknown. {@code emotes}: the chat once more with the platform's
 * own emotes in their places ("tiktok:123"), null when there are none (see Emotes).
 * {@code role}: "host" or "mod" as the platform says, null for everybody else. {@code mentions}: who the platform says was @'d, one id a line.
 */
public record ViewerEvent(String type, String userId, String nickname, int count, String giftName, int diamonds,
                          String text, String eventId, String image, String platform, String platformId, String emotes, String role, String mentions) {
    public ViewerEvent(String type, String userId, String nickname, int count, String giftName, int diamonds,
                       String text, String eventId, String image, String platform, String platformId, String emotes) {
        this(type, userId, nickname, count, giftName, diamonds, text, eventId, image, platform, platformId, emotes, null, null);
    }

    public ViewerEvent(String type, String userId, String nickname, int count, String giftName, int diamonds,
                       String text, String eventId, String image, String platform, String platformId) {
        this(type, userId, nickname, count, giftName, diamonds, text, eventId, image, platform, platformId, null);
    }

    public ViewerEvent(String type, String userId, String nickname, int count, String giftName, int diamonds,
                       String text, String eventId, String image) {
        this(type, userId, nickname, count, giftName, diamonds, text, eventId, image, null, null);
    }

    /**
     * The name the arena knows a viewer by while it runs: TikTok's @name as ever, for other platforms "youtube/<permanent id>".
     * So the same name on two platforms is two viewers, with two soldiers and two sets of items. (No TikTok name has a "/".)
     */
    public static String inside(String platform, String platformId, String user) {
        if (platform == null || platform.equalsIgnoreCase("tiktok") || user.startsWith(platform + "/")) return user;
        return platform + "/" + (platformId != null ? platformId : user);
    }

    /** Where this viewer is remembered (see ViewerStore); null for test viewers and when the platform gave no permanent id. */
    public String saveKey() {
        return platform == null || platformId == null ? null : platform + ":" + platformId;
    }

    public ViewerEvent(String type, String userId, String nickname, int count, String giftName, int diamonds,
                       String text, String eventId) {
        this(type, userId, nickname, count, giftName, diamonds, text, eventId, null);
    }

    public String display() {
        return nickname != null && !nickname.isBlank() ? nickname : userId;
    }
}
