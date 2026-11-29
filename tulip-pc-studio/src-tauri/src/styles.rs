use crate::config::{CustomStyle, StudioConfig};
use serde::{Deserialize, Serialize};
use std::collections::HashSet;

pub const DEFAULT_STYLE_ID: &str = "clean_line_art";

const BASE_PRESERVATION: &str = "Pure white #FFFFFF unshaded background, crisp black lines only, no gray wash, no color fill, keep exact subject likeness, composition, and proportions.";

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct StyleInfo {
    pub id: String,
    pub name: String,
    pub short_code: String,
    pub default_prompt: String,
    pub prompt: String,
    pub is_custom: bool,
    pub is_builtin: bool,
    pub enabled: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct StyleCatalogEntry {
    pub id: String,
    pub name: String,
    pub short_code: String,
}

pub fn short_code_for_builtin(id: &str) -> &'static str {
    match id {
        "clean_line_art" => "CL",
        "portrait_line_art" => "PL",
        "ink_drawing" => "IK",
        "contour_sketch" => "CT",
        "outline_drawing" => "OL",
        "pen_sketch" => "PN",
        "pencil_sketch" => "PC",
        "face_outline_sketch" => "FO",
        "continuous_line_art" => "CN",
        "minimal_line_drawing" => "MN",
        "anime_line_art" => "AN",
        "comic_line_art" => "CM",
        "cartoon_sketch" => "CR",
        "engraving_style" => "EG",
        "etching_sketch" => "ET",
        "technical_drawing" => "TD",
        "blueprint_sketch" => "BP",
        "wireframe_sketch" => "WF",
        "geometric_line_art" => "GM",
        "abstract_line_art" => "AB",
        "quick_sketch" => "QK",
        "rough_sketch" => "RG",
        "scribble_sketch" => "SC",
        "simple_sketch" => "SM",
        "doodle_style" => "DD",
        "icon_style_line" => "IC",
        "stick_drawing" => "ST",
        _ => "ST",
    }
}

pub fn default_styles_list() -> Vec<(&'static str, &'static str, String)> {
    vec![
        (
            "clean_line_art",
            "Clean Line Art",
            format!(
                "Convert this photo into a highly detailed, crisp black-and-white fine-liner ink line art drawing. Use delicate varied thin pen line weights with clean outer contours and very fine thin inner lines. Faithfully preserve layered hair strands, eyelashes, eyebrows, facial features, and fabric creases. Zero crosshatching, zero stippling. {}",
                BASE_PRESERVATION
            ),
        ),
        (
            "portrait_line_art",
            "Portrait Line Art",
            format!(
                "Convert this photo into a refined black-and-white portrait line art drawing with expressive fine-liner contours, graceful facial plane lines, delicate hair locks, eyelashes, and subtle garment folds. Zero shading wash, zero stippling. {}",
                BASE_PRESERVATION
            ),
        ),
        (
            "ink_drawing",
            "Ink Drawing",
            format!(
                "Convert this photo into a bold black-and-white traditional dip-pen and brush ink drawing. Use confident expressive variable-width ink strokes, crisp shadows in solid black ink, and clean highlights. {}",
                BASE_PRESERVATION
            ),
        ),
        (
            "contour_sketch",
            "Contour Sketch",
            format!(
                "Convert this photo into a pure black-and-white contour line sketch focusing on clean outer silhouettes and essential interior structural contour lines with minimal clutter. {}",
                BASE_PRESERVATION
            ),
        ),
        (
            "outline_drawing",
            "Outline Drawing",
            format!(
                "Convert this photo into a clear, crisp black-and-white outline drawing with uniform medium-fine ink outlines suitable for tracing and coloring, avoiding internal shading. {}",
                BASE_PRESERVATION
            ),
        ),
        (
            "pen_sketch",
            "Pen Sketch",
            format!(
                "Convert this photo into a fine-nib ballpoint and fountain pen sketch in black ink on pure white paper, with crisp linear strokes and light directional pen hatching only where needed for depth. {}",
                BASE_PRESERVATION
            ),
        ),
        (
            "pencil_sketch",
            "Pencil Sketch",
            format!(
                "Convert this photo into a realistic black-and-white graphite pencil sketch on pure white paper, with fine crisp pencil linework, delicate tonal hatching strokes, and clean bright highlights. {}",
                BASE_PRESERVATION
            ),
        ),
        (
            "face_outline_sketch",
            "Face Outline Sketch",
            format!(
                "Convert this photo into a delicate black-and-white face and head outline sketch emphasizing exact eye, brow, nose, lip, jawline, and hair boundary lines with minimal interior detail. {}",
                BASE_PRESERVATION
            ),
        ),
        (
            "continuous_line_art",
            "Continuous Line Art",
            format!(
                "Convert this photo into an artistic black-and-white single continuous-line art drawing where smooth flowing uninterrupted pen lines trace the main contours and facial features. {}",
                BASE_PRESERVATION
            ),
        ),
        (
            "minimal_line_drawing",
            "Minimal Line Drawing",
            format!(
                "Convert this photo into a minimalist black-and-white line drawing using sparse, elegant, ultra-clean essential strokes with generous pure white negative space. {}",
                BASE_PRESERVATION
            ),
        ),
        (
            "anime_line_art",
            "Anime Line Art",
            format!(
                "Convert this photo into crisp black-and-white Japanese anime/manga genga line art with razor-sharp clean ink outlines, expressive eyes, and stylized layered hair strands. {}",
                BASE_PRESERVATION
            ),
        ),
        (
            "comic_line_art",
            "Comic Line Art",
            format!(
                "Convert this photo into dynamic black-and-white Western comic book ink line art with bold exterior contours, crisp feathering, and clean dramatic shadow shapes. {}",
                BASE_PRESERVATION
            ),
        ),
        (
            "cartoon_sketch",
            "Cartoon Sketch",
            format!(
                "Convert this photo into a charming black-and-white cartoon ink sketch with smooth bold outlines, simplified clean shapes, and clear readable features. {}",
                BASE_PRESERVATION
            ),
        ),
        (
            "engraving_style",
            "Engraving Style",
            format!(
                "Convert this photo into a classic black-and-white copperplate engraving illustration using crisp, tightly controlled parallel and curved burin linework for form and contour. {}",
                BASE_PRESERVATION
            ),
        ),
        (
            "etching_sketch",
            "Etching Sketch",
            format!(
                "Convert this photo into a fine black-and-white intaglio etching sketch with delicate needle-sharp linework and subtle cross-hatched tonal accents. {}",
                BASE_PRESERVATION
            ),
        ),
        (
            "technical_drawing",
            "Technical Drawing",
            format!(
                "Convert this photo into a precise black-and-white technical drafting illustration with crisp, exact 0.2mm fineliner line weights, clean geometric edges, and zero artistic smudge. {}",
                BASE_PRESERVATION
            ),
        ),
        (
            "blueprint_sketch",
            "Blueprint Sketch",
            format!(
                "Convert this photo into a crisp black-and-white architectural blueprint-style line draft with precise orthographic-like contour lines, subtle construction ticks, and clean structural edges. {}",
                BASE_PRESERVATION
            ),
        ),
        (
            "wireframe_sketch",
            "Wireframe Sketch",
            format!(
                "Convert this photo into a clean black-and-white 3D surface wireframe mesh sketch with crisp topological contour curves and intersecting structural grid lines following the form. {}",
                BASE_PRESERVATION
            ),
        ),
        (
            "geometric_line_art",
            "Geometric Line Art",
            format!(
                "Convert this photo into a crisp black-and-white geometric line art drawing interpreting curves and planes through clean straight segments, facets, and sharp angular contours. {}",
                BASE_PRESERVATION
            ),
        ),
        (
            "abstract_line_art",
            "Abstract Line Art",
            format!(
                "Convert this photo into an expressive black-and-white abstract line art drawing with bold rhythmic sweeping ink strokes while keeping the subject clearly recognizable. {}",
                BASE_PRESERVATION
            ),
        ),
        (
            "quick_sketch",
            "Quick Sketch",
            format!(
                "Convert this photo into a fresh, lively black-and-white quick gesture sketch with swift energetic ink lines capturing the pose and key proportions effortlessly. {}",
                BASE_PRESERVATION
            ),
        ),
        (
            "rough_sketch",
            "Rough Sketch",
            format!(
                "Convert this photo into a raw, expressive black-and-white rough studio sketch with overlapping exploratory construction lines and loose energetic pen strokes. {}",
                BASE_PRESERVATION
            ),
        ),
        (
            "scribble_sketch",
            "Scribble Sketch",
            format!(
                "Convert this photo into an artistic black-and-white scribble line sketch built from dense, expressive looping pen lines that define form and contours. {}",
                BASE_PRESERVATION
            ),
        ),
        (
            "simple_sketch",
            "Simple Sketch",
            format!(
                "Convert this photo into a clean, easy-to-trace black-and-white simple sketch with straightforward medium-thin lines and zero clutter. {}",
                BASE_PRESERVATION
            ),
        ),
        (
            "doodle_style",
            "Doodle Style",
            format!(
                "Convert this photo into a playful black-and-white hand-drawn doodle ink illustration with clean rounded marker outlines and charming simplified details. {}",
                BASE_PRESERVATION
            ),
        ),
        (
            "icon_style_line",
            "Icon Style Line",
            format!(
                "Convert this photo into a crisp black-and-white flat icon-style monoline vector illustration with uniform rounded-cap strokes and clean simplified geometry. {}",
                BASE_PRESERVATION
            ),
        ),
        (
            "stick_drawing",
            "Stick Drawing",
            format!(
                "Convert this photo into an ultra-simplified black-and-white minimalist stick-figure and basic geometric contour drawing using only essential lines and shapes. {}",
                BASE_PRESERVATION
            ),
        ),
    ]
}

pub fn get_styles_info(config: &StudioConfig) -> Vec<StyleInfo> {
    let disabled: HashSet<&str> = config.disabled_styles.iter().map(|s| s.as_str()).collect();
    let deleted: HashSet<&str> = config.deleted_styles.iter().map(|s| s.as_str()).collect();
    let mut out: Vec<StyleInfo> = default_styles_list()
        .into_iter()
        .filter(|(id, _, _)| !deleted.contains(*id))
        .map(|(id, name, def)| {
            let custom = config.custom_prompts.get(id).filter(|s| !s.trim().is_empty());
            StyleInfo {
                id: id.to_string(),
                name: name.to_string(),
                short_code: short_code_for_builtin(id).to_string(),
                default_prompt: def.clone(),
                prompt: custom.cloned().unwrap_or(def),
                is_custom: custom.is_some(),
                is_builtin: true,
                enabled: !disabled.contains(id),
            }
        })
        .collect();

    for cs in &config.custom_styles {
        out.push(StyleInfo {
            id: cs.id.clone(),
            name: cs.name.clone(),
            short_code: cs.short_code.clone(),
            default_prompt: cs.prompt.clone(),
            prompt: cs.prompt.clone(),
            is_custom: true,
            is_builtin: false,
            enabled: cs.enabled,
        });
    }
    out
}

pub fn get_active_style_catalog(config: &StudioConfig) -> Vec<StyleCatalogEntry> {
    let disabled: HashSet<&str> = config.disabled_styles.iter().map(|s| s.as_str()).collect();
    let deleted: HashSet<&str> = config.deleted_styles.iter().map(|s| s.as_str()).collect();
    let mut out: Vec<StyleCatalogEntry> = default_styles_list()
        .into_iter()
        .filter(|(id, _, _)| !disabled.contains(*id) && !deleted.contains(*id))
        .map(|(id, name, _)| StyleCatalogEntry {
            id: id.to_string(),
            name: name.to_string(),
            short_code: short_code_for_builtin(id).to_string(),
        })
        .collect();

    for cs in &config.custom_styles {
        if cs.enabled {
            out.push(StyleCatalogEntry {
                id: cs.id.clone(),
                name: cs.name.clone(),
                short_code: cs.short_code.clone(),
            });
        }
    }
    out
}

pub fn resolve_style_prompt(requested_id: &str, config: &StudioConfig) -> (String, String) {
    if let Some(cs) = config.custom_styles.iter().find(|c| c.id == requested_id) {
        let prompt = config
            .custom_prompts
            .get(&cs.id)
            .filter(|s| !s.trim().is_empty())
            .cloned()
            .unwrap_or_else(|| cs.prompt.clone());
        return (cs.id.clone(), prompt);
    }

    let list = default_styles_list();
    let found = list
        .iter()
        .find(|(id, _, _)| *id == requested_id)
        .or_else(|| list.iter().find(|(id, _, _)| *id == DEFAULT_STYLE_ID))
        .unwrap();

    let style_id = found.0.to_string();
    let prompt = config
        .custom_prompts
        .get(&style_id)
        .filter(|s| !s.trim().is_empty())
        .cloned()
        .unwrap_or_else(|| found.2.clone());
    (style_id, prompt)
}

pub fn slugify_custom_style_id(name: &str, existing: &[CustomStyle]) -> String {
    let mut slug = String::from("custom_");
    let mut prev_underscore = true;
    for ch in name.chars() {
        if ch.is_ascii_alphanumeric() {
            slug.push(ch.to_ascii_lowercase());
            prev_underscore = false;
        } else if !prev_underscore {
            slug.push('_');
            prev_underscore = true;
        }
    }
    while slug.ends_with('_') && slug.len() > "custom_".len() {
        slug.pop();
    }
    if slug == "custom_" {
        slug.push_str("style");
    }

    let mut candidate = slug.clone();
    let mut idx = 2usize;
    while existing.iter().any(|c| c.id == candidate)
        || default_styles_list().iter().any(|(id, _, _)| *id == candidate)
    {
        candidate = format!("{}_{}", slug, idx);
        idx += 1;
    }
    candidate
}
