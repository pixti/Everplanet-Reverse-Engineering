package dev.everplanet.server.game;

import dev.everplanet.server.character.CharacterFactory;
import dev.everplanet.server.character.ChaSelectSerializer;
import dev.everplanet.server.character.Progression;
import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.data.Lazy;
import dev.everplanet.server.item.ItemData;
import dev.everplanet.server.item.RepairCost;

/**
 * Entry point to every game data source. Each domain object loads its tables lazily, so building a GameData is cheap
 * and a feature pays only for the tables it uses.
 *
 * <p>Composition instead of a god class: the domain objects ({@link ItemData}, {@link Progression}, ...) own their
 * tables and rules; this class only wires them together and is passed to the game logic.
 */
public final class GameData {

    private final DataRoot root;
    private final int bagSize;
    private final ItemData items;
    private final Progression progression;
    private final RepairCost repairCost;
    private final Lazy<ChaSelectSerializer> chaSelect;
    private final Lazy<CharacterFactory> factory;

    public GameData(DataRoot root, int bagSize) {
        this.root = root;
        this.bagSize = bagSize;
        this.items = new ItemData(root);
        this.progression = new Progression(root);
        this.repairCost = new RepairCost(items);
        this.chaSelect = Lazy.of(() -> new ChaSelectSerializer(root, bagSize));
        this.factory = Lazy.of(() -> new CharacterFactory(root, items, progression));
    }

    public DataRoot root() {
        return root;
    }

    public int bagSize() {
        return bagSize;
    }

    public ItemData items() {
        return items;
    }

    public Progression progression() {
        return progression;
    }

    public RepairCost repairCost() {
        return repairCost;
    }

    public ChaSelectSerializer chaSelect() {
        return chaSelect.get();
    }

    public CharacterFactory characterFactory() {
        return factory.get();
    }
}
