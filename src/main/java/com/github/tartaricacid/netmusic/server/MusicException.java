package com.github.tartaricacid.netmusic.server;

/**
 * 能直接告诉玩家原因的失败。只带语言文件的键，不带网址或账号信息。
 */
public class MusicException extends Exception {
    public final String langKey;

    public MusicException(String langKey) {
        super(langKey);
        this.langKey = langKey;
    }
}
