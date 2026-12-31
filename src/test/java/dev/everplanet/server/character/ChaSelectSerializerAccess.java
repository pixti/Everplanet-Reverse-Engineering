package dev.everplanet.server.character;

/** test access to package-private serializer steps. */
public final class ChaSelectSerializerAccess {

    private ChaSelectSerializerAccess() {
    }

    public static void openMaps(byte[] tail, CharacterSave save) {
        ChaSelectSerializer.openMaps(tail, save);
    }

    public static byte[] titleList(byte[] tail, CharacterSave save) {
        return ChaSelectSerializer.titleList(tail, save);
    }
}
