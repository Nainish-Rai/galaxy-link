package local.galaxylink;

/** The sharing operations. `ops_share.blood` lists the same numbers. `Core.call` locks around them. */
final class CoreShare {
    static final int DROP = 200, RESERVE = 201, DROP_SEND = 202, DROP_CHUNK = 203, DROP_ACKED = 204, DROP_FINISH = 205;
    static final int DROP_READY = 206, DROP_DATA = 207, DROP_VERIFY = 208, DROP_SAVED = 209, DROP_CLOSE = 210;
    static final int DROP_CANCEL = 211, DROP_STATUS = 212, DROP_FAILURE = 213, NAME_OK = 214, VIEW_TYPE = 215, ID_OK = 216;
    static final int PAGE = 220, HANDOFF = 221, HANDOFF_PENDING = 222, HANDOFF_PAGE = 223, HANDOFF_CLEAR = 224;
    static final int HANDOFF_SEND = 225, HANDOFF_SENT = 226, HANDOFF_GIVE_UP = 227, HANDOFF_WAITING = 228;
    static final int PHOTO = 240, ALBUM_EXPIRE = 241, ALBUM = 242, ALBUM_CLEAR = 243, PHOTO_RESULT = 244, PHOTO_THUMB = 245, PHOTO_TYPE = 246;
    static final int WEBCAM = 260, WEBCAM_STARTED = 261, WEBCAM_PENDING = 262, WEBCAM_ATTACH = 263, WEBCAM_APPROVE = 264;
    static final int WEBCAM_READY = 265, WEBCAM_PUBLISH = 266, WEBCAM_FRAME = 267, WEBCAM_CHECK = 268, WEBCAM_END = 269;
    static final int SETTINGS = 280, HOME = 281;
    private CoreShare() {}
}
