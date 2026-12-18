package realm;
import org.bukkit.block.Biome; import java.util.*;
final class Biomes {
  static Biome of(String n) {
    switch (n) {
      case "BADLANDS": return Biome.BADLANDS;
      case "BEACH": return Biome.BEACH;
      case "BIRCH_FOREST": return Biome.BIRCH_FOREST;
      case "COLD_OCEAN": return Biome.COLD_OCEAN;
      case "DARK_FOREST": return Biome.DARK_FOREST;
      case "DEEP_COLD_OCEAN": return Biome.DEEP_COLD_OCEAN;
      case "DEEP_DARK": return Biome.DEEP_DARK;
      case "DEEP_FROZEN_OCEAN": return Biome.DEEP_FROZEN_OCEAN;
      case "DEEP_LUKEWARM_OCEAN": return Biome.DEEP_LUKEWARM_OCEAN;
      case "DEEP_OCEAN": return Biome.DEEP_OCEAN;
      case "DESERT": return Biome.DESERT;
      case "DRIPSTONE_CAVES": return Biome.DRIPSTONE_CAVES;
      case "FLOWER_FOREST": return Biome.FLOWER_FOREST;
      case "FOREST": return Biome.FOREST;
      case "FROZEN_OCEAN": return Biome.FROZEN_OCEAN;
      case "FROZEN_PEAKS": return Biome.FROZEN_PEAKS;
      case "FROZEN_RIVER": return Biome.FROZEN_RIVER;
      case "GROVE": return Biome.GROVE;
      case "ICE_SPIKES": return Biome.ICE_SPIKES;
      case "JAGGED_PEAKS": return Biome.JAGGED_PEAKS;
      case "LUKEWARM_OCEAN": return Biome.LUKEWARM_OCEAN;
      case "LUSH_CAVES": return Biome.LUSH_CAVES;
      case "MEADOW": return Biome.MEADOW;
      case "OCEAN": return Biome.OCEAN;
      case "OLD_GROWTH_BIRCH_FOREST": return Biome.OLD_GROWTH_BIRCH_FOREST;
      case "OLD_GROWTH_PINE_TAIGA": return Biome.OLD_GROWTH_PINE_TAIGA;
      case "OLD_GROWTH_SPRUCE_TAIGA": return Biome.OLD_GROWTH_SPRUCE_TAIGA;
      case "PLAINS": return Biome.PLAINS;
      case "RIVER": return Biome.RIVER;
      case "SAVANNA": return Biome.SAVANNA;
      case "SNOWY_BEACH": return Biome.SNOWY_BEACH;
      case "SNOWY_PLAINS": return Biome.SNOWY_PLAINS;
      case "SNOWY_SLOPES": return Biome.SNOWY_SLOPES;
      case "SNOWY_TAIGA": return Biome.SNOWY_TAIGA;
      case "STONY_PEAKS": return Biome.STONY_PEAKS;
      case "STONY_SHORE": return Biome.STONY_SHORE;
      case "SUNFLOWER_PLAINS": return Biome.SUNFLOWER_PLAINS;
      case "SWAMP": return Biome.SWAMP;
      case "TAIGA": return Biome.TAIGA;
      case "WINDSWEPT_FOREST": return Biome.WINDSWEPT_FOREST;
      case "WINDSWEPT_GRAVELLY_HILLS": return Biome.WINDSWEPT_GRAVELLY_HILLS;
      case "WINDSWEPT_HILLS": return Biome.WINDSWEPT_HILLS;
      case "WINDSWEPT_SAVANNA": return Biome.WINDSWEPT_SAVANNA;
      case "BAMBOO_JUNGLE": return Biome.BAMBOO_JUNGLE;
      case "CHERRY_GROVE": return Biome.CHERRY_GROVE;
      case "ERODED_BADLANDS": return Biome.ERODED_BADLANDS;
      case "JUNGLE": return Biome.JUNGLE;
      case "MANGROVE_SWAMP": return Biome.MANGROVE_SWAMP;
      case "MUSHROOM_FIELDS": return Biome.MUSHROOM_FIELDS;
      case "PALE_GARDEN": return Biome.PALE_GARDEN;
      case "SAVANNA_PLATEAU": return Biome.SAVANNA_PLATEAU;
      case "SPARSE_JUNGLE": return Biome.SPARSE_JUNGLE;
      case "WARM_OCEAN": return Biome.WARM_OCEAN;
      case "WOODED_BADLANDS": return Biome.WOODED_BADLANDS;
      default: return Biome.PLAINS;
    }
  }
  static List<Biome> all() { return Arrays.asList(Biome.BADLANDS, Biome.BEACH, Biome.BIRCH_FOREST, Biome.COLD_OCEAN, Biome.DARK_FOREST, Biome.DEEP_COLD_OCEAN, Biome.DEEP_DARK, Biome.DEEP_FROZEN_OCEAN, Biome.DEEP_LUKEWARM_OCEAN, Biome.DEEP_OCEAN, Biome.DESERT, Biome.DRIPSTONE_CAVES, Biome.FLOWER_FOREST, Biome.FOREST, Biome.FROZEN_OCEAN, Biome.FROZEN_PEAKS, Biome.FROZEN_RIVER, Biome.GROVE, Biome.ICE_SPIKES, Biome.JAGGED_PEAKS, Biome.LUKEWARM_OCEAN, Biome.LUSH_CAVES, Biome.MEADOW, Biome.OCEAN, Biome.OLD_GROWTH_BIRCH_FOREST, Biome.OLD_GROWTH_PINE_TAIGA, Biome.OLD_GROWTH_SPRUCE_TAIGA, Biome.PLAINS, Biome.RIVER, Biome.SAVANNA, Biome.SNOWY_BEACH, Biome.SNOWY_PLAINS, Biome.SNOWY_SLOPES, Biome.SNOWY_TAIGA, Biome.STONY_PEAKS, Biome.STONY_SHORE, Biome.SUNFLOWER_PLAINS, Biome.SWAMP, Biome.TAIGA, Biome.WINDSWEPT_FOREST, Biome.WINDSWEPT_GRAVELLY_HILLS, Biome.WINDSWEPT_HILLS, Biome.WINDSWEPT_SAVANNA, Biome.BAMBOO_JUNGLE, Biome.CHERRY_GROVE, Biome.ERODED_BADLANDS, Biome.JUNGLE, Biome.MANGROVE_SWAMP, Biome.MUSHROOM_FIELDS, Biome.PALE_GARDEN, Biome.SAVANNA_PLATEAU, Biome.SPARSE_JUNGLE, Biome.WARM_OCEAN, Biome.WOODED_BADLANDS); }
}
