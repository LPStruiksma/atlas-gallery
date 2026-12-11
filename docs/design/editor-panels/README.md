# EDIT-10 · Atlas editor tool panels — pre-build design brief

**Unit:** [#728](https://github.com/LPStruiksma/atlas-gallery/issues/728) · **Goal:** [#629](https://github.com/LPStruiksma/atlas-gallery/issues/629) · **Stage:** proposed, independent design preflight pending. **UI: yes** · **Latitude:** fidelity for tool availability, order, semantics and gestures in [EDIT-0](../../editor/PARITY.md), room for appearance under [Quiet Frame v3](../QUIET_FRAME.md). **Needs:** render. **Live check:** S24+ emulator renders and then owner-approved S24+ canary, using synthetic images. **Docs impact:** this directory only.

## Task, intent and boundary

Owner words: “full parity and similar UI and performance” and “uniquely well designed, modern and intuitive yet distinct and immediately visually recognizable as itself” ([owner intent](../../OWNER_INTENT.md)). **Not this:** no Samsung proprietary filters, sticker art, Galaxy AI implementation or assets; no UI split into separate AI Edit / Face Swap editors; no baked changes until explicit Save; no real photos or identity data in shared proof.

One viewer pencil opens **the single Atlas Editor**. A photo remains the focal object throughout choosing a tool, moving a handle, entering text, selecting a mask, previewing an AI candidate, comparing, undoing and saving. The shell of [EDIT-4 #634](https://github.com/LPStruiksma/atlas-gallery/issues/634) owns Back, Undo, Redo, Compare, Save and Save as copy. Tool surfaces are subordinate, **never** a second navigation system or a different history. M2 Transform, M3 Adjust/Filters, M4 Decorate and M5 AI tools are later implementation units, not changes made by this brief.

**Design brief: Transform.** Adjust the framing and geometry while observing the photo: movable crop handles, aspect presets, rotate/flip, straighten, auto-straighten suggestion, horizontal/vertical perspective and free-corner perspective, lasso free/shape crop, two-finger rotate and pinch/pan. Commit a reversible geometry recipe step only when the adjustment is applied.

**Design brief: Adjust.** Alter tone without losing the photo: Auto, brightness, exposure, contrast, highlights, shadows, saturation, hue, white balance/light balance, temperature/tint, RGB/component curves, Color mix H/S/L and eyedropper (at most three user-selected custom colors per Samsung help), spot add/remove/erase. Show detail/sharpness only if the S24+ parity canary verifies it. One active control and its value at a time; neutral/reset must be discoverable, but the exact numeric bounds remain **D** in the ledger.

**Design brief: Filters.** Pick an **Atlas-generated** look from real preview thumbnails, adjust its strength, create a custom filter from a user-selected reference photo, name/edit it, and copy/paste a tone/filter recipe where supported. Never imply Samsung filter artwork/catalogue is included. Use a horizontal, scrollable film of candidate looks with visible current selection.

**Design brief: Decorate.** Draw with pen/highlighter/isolated stroke eraser; place shapes, editable text, system emoji and licensed/user-made sticker layers. Handle positions, rotate/resize, z-order and later re-edit without flattening the original. Text entry calls the system IME but keeps the active text layer identifiable. Stroke eraser does not erase the underlying photograph.

**Design brief: AI tools tray.** Erase by brush or object tap-select with mask refinement; expose shadow/reflection erase only when capabilities exist; portrait blur, cutout, upscale, face restore; and **AI Edit** / **Swap person** entries. These are tools launched from the tray on the **current rendered working image** per [EDIT-5 contract](../../editor/AI_TOOLS.md), not standalone editors. Show provider/route and cost before an explicit Generate if applicable; selection alone never uploads, bills or changes history. Results remain candidates until **Use edit**, then become one undoable recipe operation. Swap person retains local-only identity processing.

## Reference decision record (not a claim of current S24+ observation)

| Source / scope | Documented behavior | Atlas adaptation and purposeful deviation |
|---|---|---|
| [Samsung official editor help S1](https://www.samsung.com/us/support/answer/ANS10003229/) · public multi-device, One UI version **not fixed** | Crop/filters, color mix, custom filter from photo, object and drawing tools | Keep behavior and tool discoverability; **do not copy** its layout, assets, names of exclusive looks, or unmeasured control bounds |
| [Samsung One UI 6 features S3](https://www.samsung.com/us/apps/one-ui/features/) · not a current S24+ screen audit | Undo/redo, reusable decoration edits, straightening and perspective | Shared editor history, editable decoration handles, non-destructive preview |
| [Samsung Object eraser S6](https://www.samsung.com/au/members/whats-new/how-to-edit-your-photos-like-a-pro-with-object-eraser/) · version dependent | Tap or outline object and erase | Brush/tap mask with explicit processing and candidate preview; local LaMa engine is Atlas, not Galaxy AI |
| [Material 3 sheets](https://developer.android.com/develop/ui/compose/components/bottom-sheets) · Android design guidance | Bounded actions in bottom sheets | Use an in-place lower tool deck, expanding only a focused picker; never cover both subject and adjustment concurrently |
| [Material 3 text fields](https://developer.android.com/develop/ui/compose/components/text-fields) · Android design guidance | Field focus/IME interaction | Editable text layer keeps an anchored photo preview; keyboard, Done and Back remain predictable |

The ledger's **D** means “needs observed device behavior,” not a hidden assumption. No source above establishes the exact current Samsung S24+ tab order, angle bounds, aspect preset catalogue, sticker catalogue or perspective limits. Before parity sign-off, record One UI/Gallery/Photo Editor versions on the device and reconcile each D row. The named Atlas categories and their sequence are this *proposed* organization, not a claim that Samsung uses these locations.

## S24+ viewport, navigation and geometry contract

The wireframes [Transform](transform.svg), [Adjust](adjust.svg), [Filters](filters.svg), [Decorate](decorate.svg) and [AI tools](ai-tools.svg) each place **two adjacent full-frame 1080 × 2340 px panels** (light/dark). Each panel uses a **360 × 780 dp planning canvas rendered at ×3** for review readability. **This is a vector design target, not a measured S24+ screenshot or asserted dp density.** The eventual S24+ screenshot must record actual density, status/nav/IME insets, font scale, orientation and viewport usable dp; adapt these design regions accordingly.

| Canvas region, in dp from top | Intended use | Rules |
|---|---|---|
| 0–24 | status / cutout safe area (illustrative) | never place handles or tappable commands under insets |
| 24–80 | shared editor command bar (56 dp) | Back, Undo/Redo, Save; overflow for Save as copy, Revert; Compare remains press-and-hold on image and accessible command |
| 80–516 | flexible **photo stage** | image fit inside available stage; maintain whole-photo context, pinch/pan and handled gestures; no tool deck covers live handle under finger |
| 516–682 | active tool deck | category-specific active controls and secondary drill-down; scroll within deck, not the image; expandable sheet only as needed |
| 682–748 | shared tool picker / category slab | Transform, Adjust, Filters, Decorate, AI tools; horizontally scrollable with text and icons; selected category is visually unmistakable |
| 748–780 | navigation/inset + safe area (illustrative) | target hit rects must remain above gesture region |

**200% text state override (schematic):** in the five `200% font` mini-frames, application commands grow from 12–14sp to 24–28sp and flow onto a second row, leaving Back and Save persistent; status-bar glyphs remain system-scaled. The photo stage is re-fitted between the two-row command header and the scrollable tool deck (still visible), while the primary Apply/Done/Run action stays in a ≥48dp target. The selected category and its neighbors use 22.8sp labels (twice the 11.4sp baseline), 48dp-tall pills and a horizontally clipped/scrollable category film rather than shrinking labels to make five fit. Tool-deck text wraps or moves into vertical overflow, not across the photo. These layouts are *design simulations*, not Android font-scale screenshots; actual font scaling, 48dp touch target bounds, focus order and scroll/reach must be verified in Compose and on S24+.

At minimum **48 dp targets**, 8 dp preview/thumbnail corners, 22 dp secondary surfaces, 24 dp rounded lapis-filled slab. Use **Funnel Display** titles and **Funnel Sans** labels with approved type roles; never invent secondary accents or ad-hoc hexes. Brand token mapping: ground, surface/mist, ink, ink-secondary, brand-fill, brand-text, on-brand, on-brand-secondary and viewer ground all come from [Quiet Frame v3](../QUIET_FRAME.md). Dark uses approved dark tokens rather than transparency-inverted light colors. Held sphere denotes active selection and progress: one lapis sphere, 2 dp white halo if it selects photo content, never a decorative row of circles.

The tool deck is conceptually **below** the image and the contextual control is a part of the **current tool**, not an extra global tab. The center preview is a synthetic landscape on every SVG. Every icon-only action needs an accessibility label; selected controls announce tool + state/value. Haptic/visual feedback may accompany commits but reduced-motion substitutes instant transitions; no autoplays. On loss of capability, show the disabled tool with a concise reason and alternative, never a false active control.

## Panel specifics and interaction sketches

### Transform — M2

Entry → Crop (free) with four 12 dp visual corner grips inside **48 × 48 dp logical hit regions**; the dashed squares in the full-frame Crop views are hit-area annotations, not visible app chrome. Ratio strip (“Free”, “Square”, “4:3”, “16:9”, “More”; **illustrative Atlas choices, verify actual compatibility**) and active Apply/Reset. The tool picker is a horizontally scrollable, named row: Crop, Rotate 90°, Flip, Straighten, Perspective, Lasso. A persistent **More tools** affordance opens a labelled list containing Flip and Lasso even when clipped from the row; no gesture-only discovery. The six appended focus frames show paired light/dark Straighten, Perspective and Lasso states; the Straighten frames also show the labelled numeric angle editor and numeric IME while retaining the photo context. No “New preset” action is part of Transform.

Straighten uses a continuous dial with a centered zero marker and readable live angle, plus an accessible **Angle · degrees** field and −/+ step buttons; the field opens the numeric keyboard, and **Done** commits only the angle entry to the active preview. Auto-straighten is a suggestion with explicit Accept and Dismiss; it is never silently applied. No angle bounds or increments are inferred here. Perspective offers Horizontal, Vertical and Free corners sub-modes; Free corners drags individual vertices while guides and their ≥48 dp logical targets remain visible on the photo. Lasso has explicit Free and Shape modes, a Close path action and visible retained-area shading; the exterior is excluded only when Apply commits the crop.

**Gesture arbitration contract:** at pointer-down, a pointer inside a handle's 48 dp hit region belongs to the nearest eligible handle for that gesture; overlapping regions resolve to the nearest handle, never to photo pan. A one-finger photo pan begins only outside all handle/control regions. Pinch/rotate is recognized only when neither pointer began on a handle or active lasso/control gesture. In Lasso mode, one pointer on the photo owns the path until close/cancel; it cannot change mid-gesture into pan or handle movement. A cancelled/invalid drag restores the previous preview and creates no partial operation. Apply records one reversible geometry step; global Undo/Redo reverse/reinstate it. Reset removes only the active uncommitted adjustment. These are design contracts to validate in Compose instrumentation, not claims that runtime arbitration is already proven.

### Adjust — M3

Entry opens the single Adjust deck with **Auto as the first visible suggestion action**, followed by the horizontally scrollable Light, Colour, Curves, Mix and Spot groups. The proposed organization is Atlas-specific; it does not claim to reproduce a current Samsung tab order. Auto is a suggestion, never an implicit edit: **Accept** stages the suggested tone result inside the current Adjust transaction; **Dismiss** closes the suggestion and leaves the staged preview unchanged. After the suggestion is accepted, Apply is still required to create a recipe/history step.

- **Light:** Brightness, Exposure, Contrast, Highlights, Shadows and Light balance. Show exactly one active slider, its current example value and a discoverable neutral/reset affordance.
- **Colour:** Saturation, Hue, White balance, Temperature and Tint. Show exactly one active slider and its current value; neutral/reset returns that active control to its neutral/default state.
- **Curves:** photograph-visible graph, RGB plus component channels, selected editable point, and explicit Add point / Remove point actions. Point dragging remains a provisional gesture until Apply.
- **Mix:** selected colour with Hue, Saturation and Luminance controls, an eyedropper, and no more than **three** user-sampled custom swatches. When all three slots are occupied, Add sample is unavailable; removing one frees a slot.
- **Spot:** Add, Remove and Brush erase modes. The active brush is drawn as a bounded circle on the photo; the boundary remains visible during touch/drag and the action affects the staged spot adjustment only.

Numeric ranges, increments, units and engine-specific limits remain **D** until sourced from the engine or a canary. Example slider readouts in the SVG demonstrate a value label only; they are not proposed bounds or calibrated S24+ readings.

#### EDIT-14D — Adjust entry, staged transaction and panel-specific states

The matching [Adjust SVG](adjust.svg) contains paired light/dark 360 × 780 dp planning frames (main frames at ×3 = 1080 × 2340 px; focused state frames at ×2 = 720 × 1560 px). All frames retain the same synthetic photo context and use the approved Quiet Frame v3 light/dark tokens. They are proposed vector design evidence, not Android renders, measured S24+ behavior or proof of runtime geometry.

| State | Visible evidence and behavior |
|---|---|
| First entry / Auto | Auto is the first visible suggestion action, before the Light / Colour / Curves / Mix / Spot group strip. Its suggestion has separate **Accept** and **Dismiss** actions. Accept stages one Auto result; Dismiss leaves the preview unchanged. |
| Light slider | Active Exposure slider, example current value, visible neutral value and Reset. The track, thumb and step affordance are touch/drag targets; drag updates only the staged preview. |
| Curves | RGB and component-channel selection, graph with a selected point, and explicit Add point / Remove point affordances. The selected point is draggable; add/remove and drag remain provisional until Apply. |
| Mix | Hue / Saturation / Luminance controls, eyedropper, and exactly three visible custom sampled swatches in the full state. No fourth sample is shown or implied. |
| Spot | Add / Remove / Brush erase mode selection and a visible bounded brush circle over the photo. The brush ring denotes the active affected area; it is not an unbounded gesture or measured device brush size. |

**Three distinct transaction actions are always visible in the normal Adjust deck:**

- **Cancel** discards the current uncommitted Adjust preview and any in-progress gesture, returning to the state before this Adjust transaction. It is not Reset and does not create a history step.
- **Reset** returns only the active control or subtool to its neutral/default state within the current staged transaction. It does not discard the rest of the Adjust preview and is not a synonym for Cancel.
- **Apply** commits the staged Adjust change as **one** recipe/history step, regardless of the number of slider frames or provisional gestures. It is not a Save action. The editor shell remains the sole owner of Save / Save as copy; this panel adds no save path.

The shell Back action never silently commits or discards a pending Adjust transaction. With staged changes present, it first offers **Discard changes** or **Keep editing**; the explicit Cancel action remains available in the deck. After Apply, shell Undo reverses the one committed Adjust history step. Reset and Dismiss do not add history entries.

**Interaction and accessibility annotations apply to every focused state:** focus order is shared shell controls → photo context → Auto suggestion / selected group → active value and control → Cancel → Reset → Apply. Every action and draggable control has a ≥48 dp logical hit area, including slider thumb/step actions, curve point and Add/Remove actions, eyedropper and swatch actions, Spot mode buttons and the bounded brush target. Sliders and points support touch/drag with a visible active value/selection; the photo remains visible above the deck while editing and is not obscured by an expanded picker. At 200% font, labels wrap or move into a vertically scrollable deck, the action row can grow to two lines while preserving ≥48 dp targets, and a meaningful photo anchor remains visible; no labels are shrunk or clipped to keep all groups on one line. Actual TalkBack traversal, logical hit rectangles, font scaling, insets and reach must still be validated in Compose and on the later S24+ canary.


### Filters — M3

Entry → a horizontal row of same-crop *photographic planning thumbnails* showing Original first and Coast/Linen/Amber afterward, plus a held-sphere current indicator; no proprietary Samsung art. Coast, Linen and Amber are raster previews evaluated from the shipped Atlas LUTs at their catalogue preview strengths. A chosen look opens Strength and Reset. “From photo” launches a scoped system photo picker (user-selected reference only) and offers “Name filter” before adding to user filters. Copy/Paste recipes live in panel overflow; unavailable Paste explains why. A failure to decode a reference leaves the working edit unchanged and exposes Choose another photo.

**EDIT-15D (#943) — renderer-backed planning-evidence supplement.** The accompanying [Filters SVG](filters.svg) contains paired light/dark 360 × 780 dp source frames at ×3 and consistently scaled picker/recipe state cards. The thumbnail film embeds the repository sample photograph previously recorded as `docs/design/world-start-1777/photos/picsum-10.jpg` (Git blob `a14b7185924d4b4eb61bab9a657070a9bbd15ecf`, decoded JPEG SHA-256 `a52880b00485e5dc3b9699430716d3bd53b3c5cb80d383a86827ef61d32ba41e`). The [WORLD-START source record](../world-start-1777/README.md) attributes the Lorem Picsum samples to Unsplash licensing. Original and the three LUT previews retain the same center crop. Picker-state anchors remain invented vectors. These are browser renders of design evidence, not Android screenshots, measured S24+ behavior or a Design PASS.

| Filters state | Inspected planning evidence | Required behavior for eventual implementation |
|---|---|---|
| Base (light/dark) | Original first; Coast 64%, Linen 66% and Amber 48% are actual encoded-sRGB trilinear `AtlasLut.samplePercent` results from the same crop; selected corner uses the held sphere; Strength/Reset remain visible | Preserve the same source/crop and leave Original unmodified. The LUT binaries are `atlas-coast` (SHA-256 `2a86f90bac520ee9e02d4d094b31829af43ebea560a37c98e31217c1c9661a98`), `atlas-linen` (`418b5dc070e2faf86b512cc893036dd3a949a6ccc2e5f98977ffa04ffcd50279`) and `atlas-amber` (`fd8c08e2cf642f709a1f0f9c7ccdaa2e2c77193cb78e9d59cbf76fa9506b0b15`) |
| Selection and strength | Quiet Frame light brand-fill `#2639C9`, dark `#3448E0`, 2 dp white halo on selected sphere; no rectangular selection stroke | Preserve visible selected look when strength changes; Reset is reversible and does not create a second Save route |
| Reference picker open | Compact retained working-photo anchor, ordered Back → photo → reference grid → Cancel | Use only a user-selected scoped reference; keep logical targets ≥48 dp and safe top/bottom system insets |
| Empty picker | “No photos available for a reference filter” with Back to Filters | Return to From photo without changing filter, strength, recipe or Undo |
| Large / scrolling picker | Scrollable grid and held-sphere selected-reference marker | Scroll independently; announce index/count and keep keyboard/TalkBack focus reachable |
| Cancelled picker | Retained working-photo anchor and unchanged-state annotation | Preserve pixels and history cursor; no recipe or Undo entry; return focus to From photo |
| Corrupt reference | “Choose another photo” recovery and unchanged-state annotation | Do not decode into a partial LUT or modify the working edit; rechoose is ≥48 dp and no Undo step occurs |
| Recipe overflow | Copy recipe plus disabled Paste unavailable | Announce the compatibility reason. Copy only changes clipboard; compatible Paste is preview-only until Apply creates one reversible recipe step |

**Deterministic raster pipeline and manifest.** `/tmp/AtlasThumbs.java` was a JDK 21 `ImageIO` helper transcribing `AtlasLut.fromBytes` and `samplePercent`: verify `ATLASLUT1`, read the 33³ samples with red varying fastest, center-crop the decoded JPEG to 72:62, bicubic-resample to 72 × 62 encoded-sRGB pixels, trilinearly sample the LUT, mix at the integer strength, round to 8-bit, and write JPEG at quality 0.90. Its SHA-256 was `bd7ba728698fb1a04f12c6e317d7d3469ab93f167268ed83cacde617abd65e55`. The exact executed transform and render commands were:

```bash
javac /tmp/AtlasThumbs.java
java -cp /tmp AtlasThumbs /tmp/edit15-source.jpg app/src/main/assets/editor/luts/atlas-coast.lut 64 /tmp/coast.jpg app/src/main/assets/editor/luts/atlas-linen.lut 66 /tmp/linen.jpg app/src/main/assets/editor/luts/atlas-amber.lut 48 /tmp/amber.jpg
NODE_PATH=/root/.nvm/versions/node/v20.20.2/lib/node_modules node /tmp/render-filters.js docs/design/editor-panels/filters.svg /tmp/filters-render
```

**Takeover repair (claude/dev, 2026-12-11, Review [7632622834](https://github.com/LPStruiksma/atlas-gallery/pull/1759#issuecomment-7632622834)).** The `/tmp` helper above was not committed, so it was rebuilt from `AtlasLut.kt` (source below) and run on `picsum-10.jpg`. It reproduces the three recorded JPEG hashes byte for byte, which confirms the recorded hashes were right and only the embedded Linen and Amber bytes (hand-copied from a Codex patch comment) were wrong. All three tiles are now embedded straight from the helper's output files by script (`base64.b64encode(file bytes)`, regex replace of each `href`), never by hand. Checks on the embedded bytes: strict base64 (`b64decode(validate=True)`, length a multiple of 4), JPEG SOI `FFD8` and EOI `FFD9`, full decode at 72 × 62 by Pillow (no flat-grey rows), Java ImageIO and ImageMagick `identify -regard-warnings` (no warnings), and decoded SHA-256 equal to the values below.

<details><summary>AtlasThumbs.java (JDK 21; <code>javac AtlasThumbs.java && java AtlasThumbs picsum-10.jpg atlas-coast.lut 64 coast.jpg atlas-linen.lut 66 linen.jpg atlas-amber.lut 48 amber.jpg</code>)</summary>

```java
import javax.imageio.*; import javax.imageio.stream.*; import java.awt.*; import java.awt.image.*; import java.io.*; import java.nio.file.*;
public class AtlasThumbs {
  static int W=72,H=62;
  public static void main(String[] a) throws Exception {
    BufferedImage src=ImageIO.read(new File(a[0]));
    int sw=src.getWidth(), sh=src.getHeight(); int cw=sw, ch=(int)Math.round(sw*H/(double)W);
    if (ch>sh){ ch=sh; cw=(int)Math.round(sh*W/(double)H);} int cx=(sw-cw)/2, cy=(sh-ch)/2;
    BufferedImage crop=src.getSubimage(cx,cy,cw,ch);
    BufferedImage small=new BufferedImage(W,H,BufferedImage.TYPE_INT_RGB);
    Graphics2D g=small.createGraphics(); g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BICUBIC);
    g.drawImage(crop,0,0,W,H,null); g.dispose();
    for (int i=1;i+2<a.length;i+=3){
      byte[] b=Files.readAllBytes(Paths.get(a[i])); int strength=Integer.parseInt(a[i+1]);
      String magic=new String(b,0,9,"US-ASCII"); if(!magic.equals("ATLASLUT1")) throw new RuntimeException("magic");
      int n=b[9]&0xff; if (b.length!=10+n*n*n*3) throw new RuntimeException("dims");
      double[] s=new double[n*n*n*3]; for(int k=0;k<s.length;k++) s[k]=(b[k+10]&0xff)/255.0;
      BufferedImage out=new BufferedImage(W,H,BufferedImage.TYPE_INT_RGB);
      for(int y=0;y<H;y++) for(int x=0;x<W;x++){
        int rgb=small.getRGB(x,y); double[] in={((rgb>>16)&255)/255.0,((rgb>>8)&255)/255.0,(rgb&255)/255.0};
        double[] o=sample(n,s,in,strength/100.0); int r=(int)Math.round(o[0]*255), gg=(int)Math.round(o[1]*255), bb=(int)Math.round(o[2]*255);
        out.setRGB(x,y,(clamp(r)<<16)|(clamp(gg)<<8)|clamp(bb));
      }
      ImageWriter w=ImageIO.getImageWritersByFormatName("jpeg").next(); ImageWriteParam p=w.getDefaultWriteParam();
      p.setCompressionMode(ImageWriteParam.MODE_EXPLICIT); p.setCompressionQuality(0.90f);
      try(ImageOutputStream os=ImageIO.createImageOutputStream(new File(a[i+2]))){ w.setOutput(os); w.write(null,new IIOImage(out,null,null),p);} w.dispose();
    }
  }
  static int clamp(int v){return Math.max(0,Math.min(255,v));}
  static double[] sample(int size,double[] samples,double[] input,double strength){
    if(strength==0) return input; double[] p=new double[3]; int[] lo=new int[3]; double[] f=new double[3];
    for(int i=0;i<3;i++){p[i]=Math.min(1,Math.max(0,input[i]))*(size-1); lo[i]=Math.min((int)Math.floor(p[i]),size-2); f[i]=p[i]-lo[i];}
    double[] filt=new double[3];
    for(int z=0;z<2;z++)for(int y=0;y<2;y++)for(int x=0;x<2;x++){
      double w=(x==0?1-f[0]:f[0])*(y==0?1-f[1]:f[1])*(z==0?1-f[2]:f[2]); int off=(((lo[2]+z)*size+lo[1]+y)*size+lo[0]+x)*3;
      for(int c=0;c<3;c++) filt[c]+=samples[off+c]*w; }
    double[] r=new double[3]; for(int c=0;c<3;c++) r[c]=input[c]+(filt[c]-input[c])*strength; return r;
  }
}
```
</details>

The inspectable transformed assets are embedded in `filters.svg` as `edit15Coast64`, `edit15Linen66` and `edit15Amber48`; their decoded byte SHA-256 values are respectively `763bcb1f600990e5bb757164d23fd23512b625fcaae44862dfddcce68408b201`, `11253ef7ff37d5b6781f22f2990b1c34d5fc28dd7da9037bc202a2383b805f6a` and `9fc210aaaa87b5c7d1ff0a123f01d1376f0f1185bf0509c2627944736c8c6ba3`. Chromium 1194 produced and the Dev visually inspected these deterministic exports: full film `ba65de902cc9dfdd191652721f3abf63b4dabd3edd1b269094e20e15dbd0b5a1` (2240 × 4240), light `24f1b366545d0fce4b08c2b1db425e190948d3eb6d35594af7affe9cc2d52553` (1080 × 2340), dark `b67010bf96fb1175484c7da30ebc8501bacfa0c3837f9774a7663065d736a7f3` (1080 × 2340), and picker/recipe states `91157aac9ce3a330e27e2efbd7a682146a000d096991e1819eccaff15b7ddb8c` (2240 × 630). Inspection covered paired native-size frames, picker open/empty/large/cancel/corrupt, disabled Paste, held-sphere halo, absent rectangular selection, retained ≥48 dp annotations, and focus/IME/inset/no-change/Undo notes. These exported PNGs are reproducible review outputs, not committed Android or S24+ evidence.

**Keyboard, insets and focus:** shell Back → Undo → Redo → Compare → Save → photo → From photo → film → Strength/Reset → overflow → category slab; overflow opens Copy → Paste → dismiss. At 200% font, reflow rather than shrink below legibility. IME first dismisses on Back; the photo stage refits above it and no action sits under gesture/navigation or cutout insets. These remain geometry intentions pending Compose accessibility, hit-region, IME and device validation. Independent Review must assess this evidence; this supplement does **not** grant Design PASS.

### Decorate — M4

Entry → tool row Pen, Highlighter, Eraser, Shape, Text, Emoji, Sticker, Layers (scroll); selection opens its focused options in the deck. Pen/Highlighter: width and color picker; Eraser affects **only decoration strokes**; Shape: line, arrow, rectangle, ellipse (snap if supported); Text: source-aligned editable box with font/size/alignment/color/background and IME; Emoji: system emoji picker; Sticker: user-made or open-license assets only. Selected objects expose rotate/resize handles **and** larger logical target hit areas, plus layer order (Forward/Back) and Delete; keep handles accessible against both dark and light photos. Re-edit is by tapping a stored layer, even after a previous Save, provided recipe data is preserved.

**Decorate repair contract (#939, reconciled by EDIT-16D2 #1085; schematic/proposed only).** The paired native 1080 × 2340 light/dark frames carry dashed ≥48 × 48 dp logical hit-region outlines (Back, Undo, Redo, Compare, Save, five tools, Layers, Done, four handles). Layers has its own header-row region (x 288–336, y 516–564 dp) and the tool row sits below it (y 566–614 dp), so no two simultaneously active regions intersect in either theme; Done is x 224–336, y 630–678 dp. The authoritative IME frames are “IME · light (EDIT-16D2)” in the state-variant row and “IME · dark (EDIT-16D2)” in the #939 row; the legacy IME variant (keyboard under Space and the category slab) and the light-only #939 “IME inset” card were replaced in place and are no longer part of the file. Held/released Compare is shown in four frames: “Compare held · light” in the state-variant row and the “EDIT-16D2 · Compare held/released pairs” row (released light, held dark, released dark). The photo-present/no layers and long-list #939 cards remain light only. All frames and cards in `decorate.svg` are planning evidence, not an Android, Compose, One UI or S24+ render and not measured device geometry. The photo-present/no-decoration-layers state is distinct from “Photo unavailable”: it keeps the photo visible and offers safe **Add text**, **Add shape** and **Start drawing** actions; none commits a layer until the user supplies content. The long Layers state is a vertically scrollable list with selected state, layer name and type, a visible position indicator, and ≥48 dp logical row/reorder targets. **Forward**, **Back** and **Delete** operate on the selected layer; keyboard/TalkBack focus is visibly reinforced. Delete creates one reversible history step, immediately announces the removed layer, and enables shared Undo; Undo restores the layer, its z-order and selection.

The IME is a system inset, **not panel chrome and not saved media**. While it is open, re-fit (do not cover) the photo so the selected text, its rotate and four resize handles and the pinned ≥48 dp **Done** action remain above the inset; the category slab, tool row and Layers are hidden while the IME is open, so no action or handle sits over the keyboard. In the IME frames the photo re-fits to y 88–320 dp, the rotate handle region is y 116–164, the resize regions end at y 246, the text field is y 368–416 and Done is x 224–336, y 428–476 dp: everything interactive ends at least 24 dp above the illustrative 500 dp edge. The first system Back dismisses the IME and preserves the active text layer; a second Back leaves text editing according to the shared editor dirty-state contract. The keyboard outline and its approximately 500 dp planning edge in the SVG are illustrative only; implementation records actual inset geometry.

**Decorate accessibility annotations (proposed).** Every Pen, Highlighter, Eraser, Shape, Text, Emoji, Sticker and Layers tool; every rotate/resize/move handle; every layer row, reorder control, Forward/Back, Delete and Done; and shared Back, Undo, Redo, Compare and Save has a logical hit region of at least **48 × 48 dp**, even when the visible glyph is smaller. The native frames outline the visible tools (Pen, Text, Shape, Emoji, Sticker); Highlighter and Eraser, which sit in the scrolled part of the tool strip, are dimensioned in the “Tool strip scrolled” light and dark cards in `decorate.svg`. At 200% font, controls wrap or scroll without shrinking labels or hiding the photo/selection/Done; focus order is shared Back → Undo → Redo → Compare → Save → photo/selected object and handles → active options/Done → tool film → Layers list and actions. One-handed layout keeps creation, Done and layer actions in the lower reachable deck while retaining the shared Save command at the top. Focus feedback combines the approved brand-filled selection with a non-colour cue (weight/outline/label), and TalkBack announces tool state, layer name/type/position, handle purpose and Undo result. All outlines/surfaces use only the Quiet Frame v3 ground, surface/mist, ink, ink-secondary, brand-fill, brand-text, on-brand and on-brand-secondary tokens; synthetic photograph colours are content, not UI tokens.

### AI tools — M5

Entry → local Erase (Brush/Tap selection), Shadow, Reflection, Portrait blur, Cutout, Upscale, Restore, then **AI Edit** and **Swap person** in the same horizontally scrollable tray/deck. Selection of Erase overlays an editable mask on the *displayed working image*; refine/clear mask and only then Run. AI Edit shows prompt, current-image source, explicit provider/estimated charge/route and Generate. Swap person uses a local identity picker and keeps its consent/route semantics; no identities appear in any shared screenshot. Process: **Select → Prepare/confirm → Processing → Candidate compare → Use edit / Discard → single history step**, never Save or overwrite inside a tool. Errors preserve photo, recipe and existing undo position. Loading uses the held sphere and truthful stage/progress if available, without covering the image. Unknown outcome shows “Check result” / “Try again” only when compatible with provider journal, not blind double-charge.

## Required state / accessibility proof matrix — applies to *each* of five panels

| State | Visible composition, safe action and eventual render requirement |
|---|---|
| Light and dark / idle | Paired SVG base frames supplied; actual implementation needs exact-head paired S24+ screenshots of each panel and inspectable token values |
| Empty / no media or no saved presets (no media only) | Shell cannot edit without selected media: photo slot says “Photo unavailable”; Back remains available; Filters empty user-presets says “No saved filters yet. Create one from a photo.” AI picker empty says “No local people to choose. Add a person in Collections.” Other panels never fabricate data |
| Decorate · photo present, no decoration layers | Distinct from “Photo unavailable”: the photo stays visible and unchanged; panel says “No decoration layers” with safe **Add text**, **Add shape**, **Start drawing** (≥48 dp). No layer exists until the user supplies content. Shown in `decorate.svg` “Photo present · no decoration layers” (light only, schematic). The older small “Empty” variant shows the *no-media* state and its “No layers yet” copy applies only when no layer can be added (no photo) |
| Decorate · long layer list | Scrollable Layers list with position indicator, selected row, name + type, ≥48 dp rows/reorder, Forward/Back/Delete on the selected layer, non-colour focus line, Delete → one Undo step restoring layer, z-order and selection. Shown in `decorate.svg` “Long layer list” (selected 3 of 12; light only, schematic) |
| Loading / progress | Photo remains visible if cached; tool value/selection disabled only while necessary; held-sphere progress plus action-specific message (“Preparing preview”, “Generating edit”), real progress only if known; Cancel when safe |
| Error / retry | One short explanation, Retry and safe Dismiss/Back; keep previous pixels/history; reference-picker failure returns to Filters; geometry invalid handle resets provisional move; provider failure never silently commits a candidate |
| Very large choice set | Horizontal tool strip can scroll and announces position; never render 50 tiny icons; filter library and sticker collection use scoped search/list picker; active tool is still reachable in the deck |
| Compare / Undo / Redo | Press-and-hold stage shows **unchanged media original** in outer editor (temporary, clearly indicated); on release restores working preview; nested AI candidate compare shows **pre-tool working image** instead; global Undo/Redo remain in shell (enabled only when applicable), feedback restores selection without hidden save. Decorate: held Compare shows only the unchanged synthetic photo (no text, pen stroke, handles or other decoration) with “Showing original · release to return” above it; release returns the working preview with the same selected layer, handles and history. Shown in `decorate.svg` “Compare held · light”, “Compare released · light”, “Compare held · dark” and “Compare released · dark” |
| One-handed reach | Critical active control, Reset/Apply and category tabs in lower reachable deck; 48 dp hits; pan/zoom can move image without accidentally moving handles; focus traverses shell → preview → active tool → categories |
| IME open | For Text or AI prompt, keyboard is an **inset, never part of saved media**: compress image stage to show selected text box/AI mask or candidate context, pin active input/action above IME; Back first dismisses keyboard, second exits active edit. Transform Straighten also has a labelled numeric Angle (degrees) field: focus opens the numeric IME, with photo context, current angle and Done remaining visible above it (shown in paired Transform focus frames). Illustrative planning frame: IME begins ~500 dp; **actual bounds depend on device**. Decorate: photo re-fits above the inset with selected text, rotate/resize handles, the text field and ≥48 dp Done, all ending by 476 dp; no category slab, action or handle over the keyboard; first Back dismisses the IME and keeps the text layer selected. Shown only in `decorate.svg` “IME · light (EDIT-16D2)” and “IME · dark (EDIT-16D2)” |
| 200% font / TalkBack / keyboard navigation | Chips can wrap/scroll; no clipped text, icon-only necessary action has a semantic label, no overlap with nav inset; preserve at least ~200 dp of meaningful preview during expanded panel by collapsing secondary rows, using a focused accessible sheet if needed. Announce slider units/steps, handle location and layer names; provide accessible numeric/step controls if drag inaccessible |
| Rotation / insets / reduce motion | Landscape prioritizes preview + side deck without abandoning shared history, safe under gesture nav and display cutout; reduced-motion uses instant state changes; no auto-sliding deck or surprise tab change |
| Large synthetic image / slow compute | Preview tile is a *placeholder only for wireframes*; actual app uses downsampled visual preview with export-quality backing; no “applied” claim until render/commit proof, no hidden scale loss; device budget per [BUDGETS](../../editor/BUDGETS.md) |

**200% and IME layout priority:** keep photo + currently manipulated object **in the same viewport** as the command to finish or dismiss. At 200% font, tool labels grow with a vertical overflow; the image shrinks but never disappears beneath a picker. For a maximized picker show a compact live photo anchor above it, or decline the picker if it cannot preserve context; test with exact emulator screenshots.

## Review, acceptance and later build proof

1. **Pre-build design preflight (independent Review):** examine five SVG files at true 1080×2340 per frame, both themes, plus this matrix. Score the [design rubric](https://github.com/LPStruiksma/autodev/blob/main/docs/design/rubric.md) checks 1–8. Check #2 as *appropriate ranked choices*: no implied ranking for LUT/emoji/color choices; label any inference as not ranked. A preflight PASS is **not** an Android UI implementation PASS.
2. **Before Dev for each separate M2–M5 UI unit:** link this design brief and its PASS. Translate dynamic schemes into a concrete Compose layout; provide **full-sized rendered** screenshots for idle, light/dark, IME, 200% font, empty/loading/error, compare and undo; document actual dp/insets. Do not substitute these SVGs for rendered proof.
3. **Functional canary:** reconcile every EDIT-0 D row and Samsung version, gesture arbitration, TalkBack, saved-layer persistence and AI privacy/journal behavior with actual tests; check exact-head CI. Android performance: first visible photo ≤300 ms; no missed deadlines in valid 10 s slider/crop traces at measured refresh; 12 MP non-AI full export ≤2 s. All S24+ values remain NOT_MEASURED until owner-approved device trace.
4. **Acceptance to close #728:** independent `Type: design-preflight` PASS naming this PR/head and the state evidence. Implementation and successful S24+ performance are **downstream** goals; no claim of passing them here.

**Frame legend:** the dark rectangles/photos and colored geometric subjects are fully synthetic, created only for design inspection. The strokes, circles and colors in the *photo* depict test content, not new UI tokens. The neutral stage shows a deliberately simplified image (not a Samsung screenshot). The SVGs are scalable, not proof of the running app.
