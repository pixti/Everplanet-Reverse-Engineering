package dev.everplanet.server.protocol;

/**
 * Server result codes of answers (the first u32 of most Pr / some Pd): the K client turns a code into the StringBag_GameMsg
 * key of its table 0xe635b0 (0x473cf0, 674 codes = index, list in F:\dev\EverPlanet\analysis\net\k-result-codes.txt).
 * T3 check: the BGM refusal 305 = LplanetNotEnoughItem.
 */
public final class ResultCodes {

    public static final int SUCCESS = 0;
    public static final int FAIL = 1;
    public static final int NOT_ENOUGH_MONEY = 18;
    public static final int ZONE_ENTER_NOT_EXIST = 21;
    public static final int CANNOT_WHEN_DEAD = 23;
    /** recipe_ProduceInvalidRecipe .. recipe_ProduceBagFull. */
    public static final int PRODUCE_INVALID_RECIPE = 41;
    public static final int PRODUCE_NOT_LEARNED_PROFESSION = 42;
    public static final int PRODUCE_NOT_LEARNED_RECIPE = 43;
    public static final int PRODUCE_INGREDIENT_INSUFFICIENT = 44;
    public static final int PRODUCE_BAG_FULL = 45;
    public static final int INVEN_LOCKED = 148;
    public static final int INVEN_FULL = 149;
    public static final int INVEN_MAX_STACK = 157;
    public static final int CANNOT_ACQUIRE_ITEM = 174;

    /** invenFull_equip 150 / _consume 151 / _ingredient 152 / _quest 153 / _etc 154 by the bag (Inventory.bagFor), else invenFull. */
    public static int invenFull(int bag) {
        return switch (bag) {
            case 200 -> 150;
            case 400 -> 151;
            case 600 -> 152;
            case 800 -> 153;
            case 1000 -> 154;
            default -> INVEN_FULL;
        };
    }
    public static final int QUEST_CANNOT_ACCEPT_INVEN_FULL = 246;
    public static final int QUEST_CANNOT_REPORT_INVEN_FULL = 267;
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
    public static final int ESALE_CANNOT_REGISTER_EXPIRABLE = 510;
    public static final int UNBIND_FROM_BAG_ITEM_ONLY = 540;
    public static final int UNBIND_EQUIP_ITEM_ONLY = 541;
    public static final int UNBIND_CASH_ITEM_NOT_AVAILABLE = 542;
    public static final int UNBIND_BIND_WHEN_USE_ONLY = 543;
    public static final int UNBIND_SELLABLE_ONLY = 544;
    public static final int UNBIND_NOT_BOUND = 545;
    public static final int UNBIND_COUNT_EXCEEDED = 546;
    public static final int UNBIND_NOT_ENOUGH_UNBINDER = 547;
    public static final int ITEM_LOCK_CANNOT_LOCK = 593;
    public static final int MONSTER_CARD_NOT_ENOUGH_CARD_INVEN = 670;
    public static final int OVERLAY_EXTENDER_INVALID = 634;
    public static final int OVERLAY_EXTENDER_NOT_EXPIRED = 635;
    public static final int ITEM_LOCK_ALREADY_LOCKED = 594;
    public static final int ITEM_LOCK_CANNOT_LOCKED_ITEM_CHANGE = 595;

    private ResultCodes() {
    }
}
