package dev.everplanet.server.protocol;

/**
 * Server result codes of answers (the first u32 of most Pr / some Pd): the K client turns a code into the StringBag_GameMsg
 * key of its table 0xe635b0 (0x473cf0, 674 codes = index, list in F:\dev\EverPlanet\analysis\net\k-result-codes.txt).
 * T3 check: the BGM refusal 305 = LplanetNotEnoughItem.
 */
public final class ResultCodes {

    public static final int SUCCESS = 0;
    public static final int FAIL = 1;
    public static final int ZONE_ENTER_NOT_EXIST = 21;
    public static final int CANNOT_WHEN_DEAD = 23;
    public static final int INVEN_FULL = 149;
    public static final int PLANET_CANNOT_MOVE_WHEN_DEAD = 273;
    public static final int PLANET_CHAR_NOT_FOUND = 283;
    public static final int PLANET_NOT_IN_PLANET = 285;
    public static final int PLANET_NOT_OWNER = 286;
    public static final int PLANET_INVALID_AREA = 288;
    public static final int PLANET_NOT_ENOUGH_LEVEL = 289;
    public static final int PLANET_NOT_ENOUGH_PLANET_LEVEL = 290;
    public static final int PLANET_NOT_ENOUGH_STAR_SEED = 291;
    public static final int PLANET_INVALID_COMMAND = 304;
    public static final int PLANET_NOT_ENOUGH_ITEM = 305;
    public static final int PLANET_CANNOT_SET_FURNI_HERE = 306;
    public static final int PLANET_FURNI_FULL = 307;
    public static final int PLANET_CANNOT_USAGE_DEPLOYING_FURNI = 309;
    public static final int PLANET_CANNOT_SET_AREA_HERE = 310;
    public static final int PLANET_CANNOT_ACT_FURNI = 311;

    private ResultCodes() {
    }
}
