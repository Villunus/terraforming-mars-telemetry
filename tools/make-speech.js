/*
 * Makes the spoken clips in speech/ with Amazon Polly (needs the aws CLI and credentials), then zips them into
 * dist/speech, the bundle the app downloads. Run from the project folder: node tools/make-speech.js
 * Announcements are two clips played back to back, so each is cut from a recording of a whole sentence at a Polly
 * speech mark, as RockHound does. Recorded alone, every piece would fall in tone as if the sentence ended there.
 *
 * Clips already there are kept; delete one to make it again. Saved as 16 kHz mu-law WAV, which Java plays.
 *
 * Add --publish to put the bundle on GitHub's "speech" release (needs the gh CLI). Every running app compares
 * speech-bundle.json there with what it has, and downloads the zip when they differ.
 */
const fs = require("fs");
const os = require("os");
const path = require("path");
const crypto = require("crypto");
const zlib = require("zlib");
const { execFile, execFileSync } = require("child_process");

const OUT = path.join(__dirname, "../speech");
const RATE = 16000;
const FADE = RATE * 0.003; // at both ends, so joins don't click
const cards = JSON.parse(fs.readFileSync(path.join(__dirname, "../src/main/resources/cards.json"), "utf8"));
// Must match Speech.slug.
const slug = (name) => name.toLowerCase().replace(/[^a-z0-9]/g, "");

/** Names Polly would read wrong as the catalog spells them. */
const SAY = { "CE Os Favorite Project": "C.E.O.'s Favorite Project", "16 Psych": "Sixteen Psyche" };

// Each clip: the sentence it's cut from, with | where it's cut, and which side of that to keep.
const clips = new Map();
const whole = (name, text) => clips.set(name, { text, keep: "all" });
const start = (name, text) => clips.set(name, { text, keep: "start" });
const end = (name, text) => clips.set(name, { text, keep: "end" });
const playedCard = (name) => end("cards/" + slug(name), `Opponent plays |${SAY[name] || name}.`);
const usedAction = (name) => end("actions/" + slug(name), `Opponent uses |${SAY[name] || name} action.`);

whole("your-turn", "Your turn.");
whole("still-your-turn", "Still your turn.");
whole("terraformed", "Mars is terraformed.");
end("words/action", "Opponent uses Birds |action."); // 1.2.13 adds this after a card's name
for (const who of ["opponent", "blue", "green", "purple", "red", "yellow", "black"]) {
  start(`who/${who}`, `${who} |builds a city.`);
  start(`who/${who}-plays`, `${who} plays |Comet.`);
  start(`who/${who}-uses`, `${who} uses |Birds action.`);
}
// Cards the catalog doesn't have: promos it's missing, and expansions the Steam game may add. Only the name is needed.
const MORE_CARDS = {
  promos: ["Anti-Desertification Techniques", "Casinos", "City Parks", "Corporate Archives", "Double Down",
    "Established Methods", "Executive Order", "Floyd Continuum", "Giant Solar Collector", "Head Start", "Hospitals", "Merger",
    "Neptunian Power Consultants", "New Partner", "Protected Growth", "Public Plans", "Static Harvesting",
    "Strategic Base Planning", "Supermarkets", "Vermin", "Weather Balloons", "We Grow As One", "Factorum",
    "Kuiper Cooperative", "Mons Insurance", "Philares", "Tycho Magnetics"],
  turmoil: ["Aerial Lenses", "Banned Delegate", "Cultural Metropolis", "Diaspora Movement", "Event Analysts", "GMO Contract",
    "Martian Media Center", "Parliament Hall", "PR Office", "Public Celebrations", "Recruitment", "Red Tourism Wave",
    "Sponsored Mohole", "Supported Research", "Vote Of No Confidence", "Wildlife Dome", "Lakefront Resorts", "Pristar",
    "Septem Tribus", "Terralabs Research", "Utopia Invest"],
  prelude2: ["Ceres Tech Market", "Cloud Tourism", "Colonial Envoys", "Colonial Representation", "Envoys From Venus",
    "Floating Refinery", "Frontier Town", "GHG Shipment", "Ishtar Expedition", "L1 Trade Terminal", "Microgravity Nutrition",
    "Red Appeasement", "Soil Studies", "Special Permit", "Sponsoring Nation", "Stratospheric Expedition", "Summit Logistics",
    "Unexpected Application", "Venus Allies", "Venus Orbital Survey", "Venus Shuttles", "Venus Trade Hub", "WG Project",
    "Applied Science", "Atmospheric Enhancers", "Board Of Directors", "Colony Trade Hub", "Corridors Of Power",
    "Early Colonization", "Floating Trade Hub", "Focused Organization", "High Circles", "Industrial Complex",
    "Main Belt Asteroids", "Nobel Prize", "Old World Mafia", "Planetary Alliance", "Preservation Program", "Project Eden",
    "Recession", "Rise To Power", "Soil Bacteria", "Space Corridors", "Space Lanes", "Suitable Infrastructure",
    "Terraforming Deal", "Venus Contract", "Venus L1 Shade", "World Government Advisor", "Ecotec", "Nirgal Enterprises",
    "Palladin Shipping", "Sagitta Frontier Services", "Spire"],
};
for (const name of Object.values(MORE_CARDS).flat()) {
  playedCard(name);
  usedAction(name); // might not have one; there's no card text here to tell
}
start("who/you", "You |build a city.");
start("who/you-plays", "You play |Comet.");
start("who/you-uses", "You use |Birds action.");
for (const card of cards) {
  playedCard(card.name);
  if (/\bAction\s*:/i.test(card.extra || "") || card.type === "corp") usedAction(card.name);
}

// The rest of "Opponent ...", named as Speech.clipsFor looks them up: kind, then the log's name for it.
const MOVES = {
  "other": "takes an action",
  "pass": "passes",
  "corp-action": "uses their corporation's action",
  "project": "uses a standard project",
  "project-aquifer": "builds an aquifer",
  "project-city": "builds a city",
  "project-greenery": "plants a greenery",
  "project-powerplant": "builds a power plant",
  "project-asteroid": "launches an asteroid",
  "project-sellpatents": "sells patents",
  "project-airscrapping": "raises Venus with air scrapping",
  "convert-heat": "spends heat to raise the temperature",
  "convert-plant": "turns plants into a greenery",
  "milestone": "claims a milestone",
  "award": "funds an award",
  "colony": "builds a colony",
  "trade": "trades with a colony",
};
const MILESTONES = ["Terraformer", "Mayor", "Gardener", "Builder", "Planner", "Diversifier", "Tactician", "Polar Explorer",
  "Energizer", "Rim Settler", "Generalist", "Specialist", "Ecologist", "Tycoon", "Legend", "Hoverlord"];
const AWARDS = ["Landlord", "Banker", "Scientist", "Thermalist", "Miner", "Cultivator", "Magnate", "Space Baron",
  "Eccentric", "Contractor", "Celebrity", "Industrialist", "Desert Settler", "Estate Dealer", "Benefactor", "Venuphile"];
const COLONIES = ["Callisto", "Ceres", "Enceladus", "Europa", "Ganymede", "Io", "Luna", "Miranda", "Pluto", "Titan", "Triton"];
/** The same move said of an opponent and of you: "builds a city", "build a city". */
function move(name, text) {
  end("moves/" + name, `Opponent |${text}.`);
  const yours = text.replace("their", "your").replace(/^\w+/, (verb) => verb.replace(/(ss|ch)es$/, "$1").replace(/s$/, (s, at) =>
    (verb[at - 1] === "s" ? s : "")));
  end("yours/" + name, `You |${yours}.`);
}
end("moves/card", "Opponent plays |a card.");
for (const [name, text] of Object.entries(MOVES)) move(name, text);
for (const name of MILESTONES) move("milestone-" + slug(name), `claims the ${name} milestone`);
for (const name of AWARDS) move("award-" + slug(name), `funds the ${name} award`);
for (const name of COLONIES) {
  move("colony-" + slug(name), `builds a colony on ${name}`);
  move("trade-" + slug(name), `trades with ${name}`);
}

function polly(ssml, file, ...output) {
  return new Promise((resolve, reject) => execFile("aws", ["polly", "synthesize-speech", "--region", "us-east-1",
    "--engine", "standard", "--voice-id", "Matthew", ...output, "--text-type", "ssml", "--text", ssml, file],
    (err) => (err ? reject(err) : resolve())));
}

/** Records the sentence and returns the part of it the clip keeps, as 16-bit samples. */
async function record({ text, keep }, file) {
  const ssml = "<speak>" + text.replace(/&/g, "&amp;").replace("|", '<mark name="cut"/>') + "</speak>";
  await polly(ssml, file, "--output-format", "pcm", "--sample-rate", String(RATE));
  const pcm = fs.readFileSync(file);
  if (keep === "all") return pcm;
  await polly(ssml, file, "--output-format", "json", "--speech-mark-types", "ssml");
  const at = Math.round((JSON.parse(fs.readFileSync(file, "utf8").trim().split("\n")[0]).time * RATE) / 1000) * 2;
  if (!(at > 0 && at < pcm.length)) throw new Error(`bad cut in "${text}"`);
  return keep === "start" ? pcm.subarray(0, at) : pcm.subarray(at);
}

function muLaw(s) {
  const sign = s < 0 ? 0x80 : 0;
  s = Math.min(Math.abs(s), 32635) + 132;
  let exp = 7;
  for (let mask = 0x4000; exp > 0 && !(s & mask); mask >>= 1) exp--;
  return ~(sign | (exp << 4) | ((s >> (exp + 3)) & 15)) & 0xff;
}

/** Trims silence, keeping 80 ms at the end so quiet word endings aren't clipped. A cut edge is left as it was. */
function wav(pcm, keep) {
  const n = pcm.length >> 1;
  const loud = (i) => Math.abs(pcm.readInt16LE(i * 2)) > 250;
  let a = 0;
  let b = n;
  if (keep !== "end") {
    while (a < b && !loud(a)) a++;
    a = Math.max(0, a - RATE * 0.02);
  }
  if (keep !== "start") {
    while (b > a && !loud(b - 1)) b--;
    b = Math.min(n, b + RATE * 0.08);
  }
  const len = b - a;
  const out = Buffer.alloc(58 + len + (len & 1));
  out.write("RIFF", 0); out.writeUInt32LE(out.length - 8, 4); out.write("WAVEfmt ", 8);
  out.writeUInt32LE(18, 16); out.writeUInt16LE(7, 20); out.writeUInt16LE(1, 22);
  out.writeUInt32LE(RATE, 24); out.writeUInt32LE(RATE, 28); out.writeUInt16LE(1, 32); out.writeUInt16LE(8, 34);
  out.write("fact", 38); out.writeUInt32LE(4, 42); out.writeUInt32LE(len, 46);
  out.write("data", 50); out.writeUInt32LE(len, 54);
  for (let i = 0; i < len; i++) out[58 + i] = muLaw(Math.round(pcm.readInt16LE((a + i) * 2) * Math.min(1, (i + 1) / FADE, (len - i) / FADE)));
  return out;
}

/** A zip with fixed dates and order, so the same clips always give the same file. */
function zip(files) {
  const parts = [];
  const central = [];
  let offset = 0;
  for (const [name, data] of files) {
    const packed = zlib.deflateRawSync(data, { level: 9 });
    const head = Buffer.alloc(26);
    head.writeUInt16LE(20, 0); head.writeUInt16LE(8, 4); head.writeUInt16LE(0x21, 8);
    head.writeUInt32LE(zlib.crc32(data), 10); head.writeUInt32LE(packed.length, 14);
    head.writeUInt32LE(data.length, 18); head.writeUInt16LE(name.length, 22);
    parts.push(Buffer.from("PK\x03\x04"), head, Buffer.from(name), packed);
    const tail = Buffer.alloc(14);
    tail.writeUInt32LE(offset, 10);
    central.push(Buffer.from("PK\x01\x02\x14\x00"), head, tail, Buffer.from(name));
    offset += 30 + name.length + packed.length;
  }
  const dir = Buffer.concat(central);
  const end = Buffer.alloc(18);
  end.writeUInt16LE(files.length, 4); end.writeUInt16LE(files.length, 6);
  end.writeUInt32LE(dir.length, 8); end.writeUInt32LE(offset, 12);
  return Buffer.concat([...parts, dir, Buffer.from("PK\x05\x06"), end]);
}

function bundle() {
  const out = path.join(__dirname, "../dist/speech");
  fs.mkdirSync(out, { recursive: true });
  const files = [...clips.keys()].sort().map((name) => [name + ".wav", fs.readFileSync(path.join(OUT, name + ".wav"))]);
  const data = zip(files);
  const info = { sha256: crypto.createHash("sha256").update(data).digest("hex"), clips: files.length, bytes: data.length,
    made: new Date().toISOString().slice(0, 10) };
  fs.writeFileSync(path.join(out, "speech-bundle.zip"), data);
  fs.writeFileSync(path.join(out, "speech-bundle.json"), JSON.stringify(info, null, 2) + "\n");
  console.log("bundle", info);
  return out;
}

const REPO = "Villunus/terraforming-mars-telemetry";
const NOTES = "The voices Terraforming Mars Telemetry speaks with. The app downloads this by itself and checks it for updates.";

function publish(out) {
  const gh = (...args) => execFileSync("gh", [...args, "-R", REPO], { stdio: ["ignore", "inherit", "pipe"] });
  try {
    gh("release", "view", "speech", "--json", "tagName");
  } catch {
    // A pre-release, so it never counts as the app's latest version.
    gh("release", "create", "speech", "--prerelease", "--title", "Speech bundle", "--notes", NOTES);
  }
  // The description last: the app checks the zip against it.
  for (const name of ["speech-bundle.zip", "speech-bundle.json"]) {
    gh("release", "upload", "speech", path.join(out, name), "--clobber");
  }
}

async function main() {
  if (process.argv.includes("--list")) {
    for (const [name, clip] of clips) console.log(name, "=", clip.text);
    return;
  }
  const tmp = fs.mkdtempSync(path.join(os.tmpdir(), "speech-"));
  for (const dir of ["actions", "cards", "moves", "who", "words", "yours"]) fs.mkdirSync(path.join(OUT, dir), { recursive: true });
  const todo = [...clips].filter(([name]) => !fs.existsSync(path.join(OUT, name + ".wav")));
  let made = 0;
  const worker = async () => {
    for (let next; (next = todo.pop());) {
      const [name, clip] = next;
      const raw = path.join(tmp, name.replace("/", "-") + ".pcm");
      fs.writeFileSync(path.join(OUT, name + ".wav"), wav(await record(clip, raw), clip.keep));
      made++;
    }
  };
  await Promise.all(Array.from({ length: 10 }, worker));
  fs.rmSync(tmp, { recursive: true });
  console.log(`made ${made} clips, ${clips.size} in all`);
  const out = bundle();
  if (process.argv.includes("--publish")) publish(out);
}
main().catch((e) => { console.error(e.message); process.exit(1); });
