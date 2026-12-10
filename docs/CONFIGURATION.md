# Configuration Reference

OreSpawn uses three JSON contracts:

| File | Schema | Purpose |
|---|---:|---|
| `config/orespawn-worldgen.json` | 8 | Installed-pack defaults for new worlds |
| `<world>/serverconfig/orespawn-worldgen.json` | 7 | Self-contained snapshot for one world |
| `config/<modid>-orespawn.json` | 5 | Optional authoritative provider override |

A provider may package schema 5 at `data/<modid>/orespawn/provider.json`.
Legacy provider schemas 1-4 remain accepted. Fluid deposits require schema 3;
biome palettes and dimension materials require schema 4. Explicit ore material
and placement-channel IDs require schema 5.

The profile for a new world is merged in this order: passive OreSpawn defaults,
packaged or API providers, provider override files, the global configuration,
the selected template, and Create World edits. The result is saved with the
world. Restart after editing JSON by hand.

An existing generated world follows a stricter safety order. Its existing
`serverconfig/orespawn-worldgen.json` always wins. If none exists, saved legacy
Mineralogy mod metadata may select the matching 1.10, 1.12, or 5.x config
contract before the world profile is first written. Installed-pack defaults,
Create World choices, and unrelated stale legacy files cannot override that
saved-world identity. See `MIGRATION.md` and the generated per-world upgrade
report for the exact decision.

## Top-Level Fields

| Field | Values | Meaning |
|---|---|---|
| `schema_version` | Contract-specific integer | Global 8, world 7, provider 5 |
| `geology_mode` | `geome`, `legacy` | Sky/geome engine or Cyano legacy engine |
| `place_fluid_deposits` | boolean | Master switch for configured fluid-deposit rules |
| `manage_vanilla_ores` | boolean | Lets OreSpawn suppress and replace claimed vanilla ore features |
| `suppress_all_ore_features` | boolean | Suppresses all standard NeoForge ore features; use only in complete packs |
| `default_template` | registry ID or empty string | Template selected for newly created server worlds |
| `formations` | object | Shape controls used only when terrain strata are active |
| `rocks` | object keyed by rule ID | Eligible rock definitions |
| `geomes` | object keyed by geome ID | Geological province weights |
| `biomes` | object keyed by biome ID | Explicit biome-to-geome weights |
| `biome_dictionary` | object keyed by NeoForge biome tag/type name | Fallback biome-to-geome weights |
| `terrain_dimensions` | object keyed by dimension ID | Dimensions and hosts eligible for terrain replacement |
| `biome_palettes` | object keyed by provider-owned rule ID | Optional native-biome overlays and surfaces |
| `dimension_materials` | object keyed by provider-owned rule ID | Aquifer fluid, snow, and ice substitutions |
| `ores` | object keyed by rule ID | Ore outputs and per-dimension placement |
| `ore_material_groups` | object keyed by material ID | Friendly names and exact block-tag aliases; imported Ore Dictionary names stay dormant |
| `ore_source_policies` | object keyed by material and dimension | Saved output mode, weights, and placement source per channel |
| `fluid_deposits` | object keyed by rule ID | Provider-owned fluids and per-dimension placement |
| `retrogen` | object | Bounded ore retrogen controls |
| `flat_bedrock` | object | Opt-in flat bedrock controls |
| `worldgen_aliases` | ID-to-ID object | Replacement output aliases resolved while baking |

Imported vanilla ore rules obey `manage_vanilla_ores`. With it off, their
settings remain saved but normal Minecraft placement is unchanged. With it on,
a valid, enabled import replaces the matching native default in its eligible
dimensions. Saved Ore Sources placement choices still take precedence. This
does not disable ordinary mod-provided ores or enable retrogen.

Built-in imported patterns share the ordinary placement channel unless a rule
sets `placement_channel` explicitly. Older saved pattern-channel selections
remain valid without rewriting the profile. Unknown and third-party patterns
retain their independent channels.

## Enumerated Values

| Setting | Accepted values |
|---|---|
| Formation algorithm | `stable_layers`, `sky_v1` |
| Formation preset | `tiny`, `small`, `average`, `large`, `huge`, `custom` |
| Rock family | `sedimentary`, `metamorphic`, `igneous_intrusive`, `igneous_volcanic` |
| Ore pattern | `default`, `vein`, `normal_cloud`, `precision`, `clusters`, `underfluids` |
| Legacy pattern aliases | `cluster`, `cloud` |
| Height distribution | `uniform`, `triangle`, `bottom_triangle`, `uniform_bottom_triangle` |
| Biome placement mode | `augment`, `replace` |
| Biome replacement scope | `all`, `minecraft_only`, `selected_namespaces` |
| Biome region size | `tiny`, `small`, `average`, `large`, `huge` |

`sky_v1` exists to preserve migrated worlds. Use `stable_layers` for new packs.

## Formations

Each of `horizontal_size`, `vertical_thickness`, `waviness`,
`edge_irregularity`, and `formation_continuity` accepts any formation preset.
When a control is `custom`, its value comes from `formations.custom`:

| Custom field | Range | Purpose |
|---|---:|---|
| `stratum_wavelength` | 16-8192 | Horizontal persistence of formations |
| `family_region_wavelength` | 16-8192 | Scale of broad family provinces |
| `vertical_thickness` | 1-255 | Typical layer thickness |
| `waviness_wavelength` | 32-2048 | Horizontal distance over which layers bend |
| `waviness_amplitude` | 0-512 | Maximum broad vertical displacement |
| `edge_wavelength` | 8-512 | Scale of boundary detail |
| `edge_amplitude` | 0-256 | Strength of boundary detail |
| `edge_octaves` | 1-8 | Number of boundary-detail scales |
| `continuity` | 0-1 | Proportion of formations retaining global identity |

For Stable Layers, the Edge Detail presets use these
`wavelength / amplitude / octaves` values:

| Preset | Edge detail |
|---|---:|
| Tiny | `48 / 4 / 1` |
| Small | `64 / 12 / 2` |
| Average | `96 / 24 / 3` |
| Large | `128 / 48 / 4` |
| Huge | `192 / 96 / 5` |

Average is calibrated to retain visible variation at later layer contacts.
Custom profiles keep their explicit values; these numbers are only used by the
named presets and as defaults for new Custom settings.

Cyano settings use `cyano.geome_size` (4-32767),
`cyano.rock_layer_noise` (1-32767), and `cyano.rock_layer_thickness` (1-255).
They are ignored by Sky.

Profiles created from a legacy Mineralogy world also retain
`cyano.enabled`, `cyano.realistic_coal_layers`, the three effective
`*_rocks` arrays, the six original `*_whitelist`/`*_blacklist` arrays, and
source/version fields. These are migration snapshots, not new settings that a
fresh pack needs to author.

## Rocks And Geomes

A rock uses `enabled`, `family`, `depth_peak`, `depth_spread`, `min_y`,
`max_y`, `weight`, and `ore_replaceable`. Provider definitions should also set
`block`; global/world entries may use the rule ID as the block ID when `block`
is omitted. `dimensions` limits membership, and `geomes` multiplies selection
weight by province. A weight of zero prevents selection in that context.

Rock heights are absolute world Y coordinates. On this Minecraft target the
editor accepts -2032 through 2031, and generation is limited to the actual
dimension's build range. OreSpawn reads that range at runtime, so a modded
floor such as -128 needs no matching OreSpawn height setting. Omitting a
rock's `min_y` or `max_y` leaves that end unrestricted within the dimension.
Explicit saved values stay unchanged: a rule with `min_y: -64` still stops at
-64 until you edit it. The same applies to provider declarations and imported
rules. Explicit ore and fluid-deposit ranges are not stretched automatically.

`depth_peak` and `depth_spread` describe a preference, not hard cutoffs. The
rock's `min_y` and `max_y` decide where it is eligible. Where no rock is
eligible, the terrain generator's original rock is left in place, including
deepslate. These changes affect new terrain only; strata have no retrogen pass.

Rock weights are relative to other eligible rocks in the same family. A low
andesite weight can still win every volcanic layer if it is the only eligible
volcanic rock. To reduce the whole family's share, lower that family's weight
in the relevant geomes. To exclude an individual rock, disable it or set its
weight to zero. Geome-specific rock weights can narrow the choice further.

Geomes contain a non-negative `base` weight and non-negative weights for each
rock family. Keys may retain the legacy unnamespaced form or use a provider
resource ID such as `examplemod:crystal_basin`; the creation editor preserves
both forms. Biome and biome-dictionary maps multiply those geome weights.
Missing optional-mod biome IDs are ignored during baking.
Exact biome-ID maps remain effective when the target uses a dynamic biome
registry. With Stable Layers, a close contest between two geomes transitions
at a deterministic position per layer so the whole underground column does
not change on one sheer plane.

Terrain dimensions require `enabled`, `host_blocks`, and `host_tags`.
`biome_ids` and `biome_namespaces` can narrow a custom dimension. The Overworld
is conventional but not automatic; Nether and End terrain remain untouched
unless a profile explicitly opts them in.

## Biome Palettes And World Materials

Biome palettes are independent of rock strata. Each palette names a
`dimension`, placement `mode`, replacement `scope`, `region_size`, `coverage`,
`fallback_weight`, optional namespace filters, and one or more weighted biome
entries. Region presets are 128, 256, 512, 1024, and 2048 blocks.

`augment` keeps the source biome as a weighted fallback. `replace` selects only
eligible palette biomes. Scope controls which source namespaces may be changed:
`minecraft_only` protects modded biomes by default, `selected_namespaces`
requires `include_namespaces`, and `all` permits every namespace except those
in `exclude_namespaces`.

Each biome entry may set `similar_biomes`, `required_similar_biomes`,
temperature/downfall ranges, and a surface object. Optional similar biomes are
ignored when absent. If a required similar biome is absent, that output entry
is disabled with one setup warning. Surface fields are `top_block`,
`filler_block`, `underwater_block`, `ceiling_block`, and `filler_depth`.

Dimension-material rules may set `default_fluid`, `deep_aquifer_fluid`,
`deep_aquifer_max_y`, `snow_block`, and `ice_block`. Fluid IDs must resolve to
blocks with non-empty fluid states. These substitutions are opt-in; a dimension
with no matching rule retains its native generator and weather materials.
See `BIOMES.md` for complete examples and practical guidance.

## Ore Fields

An ore has `enabled`, one output `block` or weighted `outputs`, and at least one
entry in `dimensions` or `dimension_selectors`. Optional fields include `native_generation`,
`suppress_vanilla`, `retrogen`, `deep_output`, and `deep_output_max_y`.

`outputs` entries can use blocks from different mods. Their weights are relative;
each entry's optional `min_y` and `max_y` are inclusive. With neither deep field
set, the eligible mixture is used at negative heights too. If no output is
eligible, the main `block` remains the fallback.

An explicit `deep_output` takes precedence over that mixture at or below
`deep_output_max_y` (default -1). Setting only the cutoff deliberately uses the
main `block` below it. To use the mixture throughout a rule's height range,
leave both deep fields out. This does not rewrite existing chunks or start
retrogen.

Each enabled ore dimension uses:

| Field | Range/default | Meaning |
|---|---|---|
| `min_y`, `max_y` | -2048 to 2048 | Inclusive placement range |
| `frequency` | 0-64 | Expected attempts per chunk |
| `quantity` | 1-64 | Fixed block budget for each attempt |
| `min_quantity`, `max_quantity` | 1-64 | Inclusive random block-budget range; both fields are required |
| `pattern` | pattern name or codec object | Deposit shape |
| `height_distribution` | one of four values | Vertical probability curve |
| `discard_chance_on_air_exposure` | 0-1 | Chance to omit candidates touching cave air |
| `spread` | 0-64 | Horizontal pattern reach |
| `vertical_spread` | 0-64 | Vertical pattern reach |
| `node_size` | 1-32 | Cluster node size |
| `length` | 1-64 | Pattern path length where supported |
| `fluid` | registry ID | Fluid used by `underfluids` |
| `placement_channel` | registry ID | Independent placement budget shared by equivalent ores in consolidated modes |

At least one of `host_families`, `host_blocks`, or `host_tags` must be present.
Hosts may be plain registry IDs or weighted objects such as
`{"tag":"minecraft:stone_ore_replaceables","weight":0.75}`. Optional
`geomes`, biome include/exclude IDs, and biome-dictionary include/exclude arrays
further narrow placement.

`frequency` is expected attempts per chunk: the integer part is guaranteed and
the fractional part is the chance of one additional attempt. A fixed
`quantity` or sampled quantity range is a placement budget, not a promise that
every candidate finds a valid host. A complete range overrides `quantity` if
both are present.

The selector `orespawn:all_except_nether_end` covers every dimension except
the vanilla Nether and End. Explicit rules in `dimensions` override selector
rules for the same ore and dimension, including explicit disabled rules.

### Material groups and source policies

Provider schema 5 may add a `material` ID to an ore. Otherwise OreSpawn infers
the material only from exact loaded block tags under `*/ores/*`; it does not
guess from a block or mod name. `ore_material_groups` stores a friendly name
and `block_tag_entries` for each group. Imported `ore_dictionary_entries`
remain dormant unless a user gives the group an exact tag mapping.

`ore_source_policies` stores one material-and-dimension decision: Keep Original
(`keep_separate`) or consolidated Balanced, Single, or Custom output selection.
The `placement_sources` object names one source rule for each placement
channel. Consolidation uses that rule's frequency, shape, depth, and hosts,
then picks the selected output for a whole deposit. It does not give every
output its own placement budget. External generators are shown for context but
cannot be suppressed by OreSpawn.

For a newly created world, two loaded ordinary MMD providers with the same
exact ore tag start Balanced. A configured Sulfur or Lithium priority chooses
the initial placement source; other conflicts use stable owner/rule-ID order.
Missing providers create no phantom ores. Existing worlds retain their saved
policy, defaulting to Keep Original on upgrade. Both global and world profile
upgrades keep a backup; editing the global defaults in the UI is saved only
when the main OreSpawn editor's Done is pressed.

## Fluid Deposits, Retrogen, And Bedrock

Each `fluid_deposits` entry has a stable provider-namespaced rule ID, an
`enabled` flag, one output fluid `block`, and one or more `dimensions`. The
output must resolve to a non-air block whose default state has a non-empty
fluid state. OreSpawn does not provide a default water, lava, or oil rule.
Players who enable standalone rock strata can create a world-owned rule from
the **Fluid Deposits** screen by choosing any installed fluid block. The UI
starts it as a covered Overworld deposit and keeps every value editable.

An enabled dimension supports `min_y`, `max_y`, `frequency`, `min_radius`,
`max_radius`, `min_vertical_radius`, `max_vertical_radius`, `max_lobes`, and
`min_solid_cover`. `min_solid_shell` defaults to `1` and requires that many
solid blocks around the sides and underside of each generated lobe; the larger
of it and `min_solid_cover` is used above the lobe. A candidate that intersects
cave air is rejected before any fluid is written. The rule also requires at
least one `host_families`, `host_blocks`,
or `host_tags` entry. Optional `biome_ids`, `excluded_biome_ids`,
`biome_dictionary`, `excluded_biome_dictionary`, and `geomes` narrow the rule.
`frequency` uses the same expected-attempts-per-chunk meaning as ores.

`retrogen.enabled` is off by default. `revision` is a non-negative marker,
`force` deliberately revisits marked chunks, and `chunks_per_tick` is 1-16.
Only ore rules with `retrogen:true` participate. Terrain strata are never
retro-generated.

Completed revisions survive chunk saves and server restarts, including time
spent with retrogen disabled. Changing settings alone does not mark a new
revision as complete. A different revision, `force:true`, or the manual
retrogen command can deliberately run another pass. Keep force off for normal
use. This repair cannot identify or remove extra ores placed by older builds,
or reconstruct completion markers those builds already lost; back up your save
before enabling retrogen.

`flat_bedrock.enabled` and `flat_bedrock.retrogen` are off by default.
`layers` is 1-5 and `dimensions` is an array of full dimension IDs.

## Validation And Server Copying

Registry IDs use `namespace:path`, for example `minecraft:calcite`. Validate
files with the schemas in `schemas/` and compare them with `examples/`.
Enabled fluid outputs must additionally resolve to real non-air fluid blocks,
and each enabled fluid dimension must have a valid host rule. Missing blocks,
ordinary solid blocks, and hostless rules are rejected before generation.

Copying a world's `serverconfig/orespawn-worldgen.json` to the same location in
a dedicated server world reproduces its choices when the same referenced mods,
blocks, biomes, dimensions, and tags are installed.
