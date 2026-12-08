package com.bkggds.denclipvault;

/** One saved clipboard entry. */
class Clip {
    long id;
    String content = "";
    Long folderId;
    String type = U.TEXT;
    boolean pinned;
    long createdAt;
    String source = "clipboard";

    Clip() {}

    Clip(String content, Long folderId, String type, String source) {
        this.content = content;
        this.folderId = folderId;
        this.type = type;
        this.source = source;
        this.createdAt = System.currentTimeMillis();
    }
}
