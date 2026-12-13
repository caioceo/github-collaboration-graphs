// Confere a resolução de imports feita em Java contra o resolvedor oficial do TypeScript.
//
// Uso: node check.js <checkout-do-repositorio> <resolucoes.tsv>
//
// O arquivo .tsv vem do ImportResolutionDumpMain (Java). Para cada import, o TypeScript resolve uma
// vez por ambiente (sem condição extra, bun, node, workerd, browser, development, production) e os
// arquivos encontrados são juntados, porque o Java liga cada import a todas as alternativas.
//
// O TypeScript acha os pacotes do workspace por node_modules, como depois de um "bun install". Se o
// checkout não tiver node_modules, o script cria atalhos temporários para os pacotes do workspace e
// os remove no final.

const ts = require('typescript');
const fs = require('fs');
const path = require('path');

const ENVIRONMENTS = [[], ['bun'], ['node'], ['workerd'], ['browser'], ['development'], ['production']];

function main() {
  const [repoArg, tsvArg] = process.argv.slice(2);
  if (!repoArg || !tsvArg) {
    console.log('Uso: node check.js <checkout-do-repositorio> <resolucoes.tsv>');
    process.exit(1);
  }
  const root = path.resolve(repoArg);
  console.log(`TypeScript ${ts.version}`);
  const created = createWorkspaceLinks(root);
  try {
    compare(root, fs.readFileSync(tsvArg, 'utf8').split('\n').filter(Boolean));
  } finally {
    removeCreated(created);
  }
}

// Remove os atalhos e as pastas criadas pelo script, da mais funda para a mais rasa.
function removeCreated(created) {
  for (const item of created.reverse()) {
    try {
      if (item.kind === 'link') fs.unlinkSync(item.path);
      else fs.rmdirSync(item.path); // só se estiver vazia
    } catch {
      // pasta não vazia ou já removida: fica como está
    }
  }
}

function mkdirTracked(dir, created) {
  if (fs.existsSync(dir)) return;
  mkdirTracked(path.dirname(dir), created);
  fs.mkdirSync(dir);
  created.push({ kind: 'dir', path: dir });
}

// ---------------------------------------------------------------- pacotes do workspace

function createWorkspaceLinks(root) {
  const created = [];
  const rootPackage = readJson(path.join(root, 'package.json'));
  let patterns = rootPackage && rootPackage.workspaces;
  if (patterns && !Array.isArray(patterns)) patterns = patterns.packages;
  if (!Array.isArray(patterns)) return created;
  patterns = patterns.filter((p) => !p.startsWith('!')).map((p) => p.replace(/^\.\//, '').replace(/\/$/, ''));

  for (const dir of listPackageDirs(root)) {
    if (!patterns.some((pattern) => matchesGlob(pattern, dir))) continue;
    const info = readJson(path.join(root, dir, 'package.json'));
    if (!info || !info.name) continue;
    const link = path.join(root, 'node_modules', ...info.name.split('/'));
    if (fs.existsSync(link)) continue;
    mkdirTracked(path.dirname(link), created);
    fs.symlinkSync(path.join(root, dir), link, 'junction');
    created.push({ kind: 'link', path: link });
  }
  const links = created.filter((item) => item.kind === 'link').length;
  if (links > 0) console.log(`Atalhos temporários em node_modules: ${links}`);
  return created;
}

function listPackageDirs(root) {
  const dirs = [];
  const visit = (dir) => {
    for (const entry of fs.readdirSync(path.join(root, dir), { withFileTypes: true })) {
      if (!entry.isDirectory() || entry.name === 'node_modules' || entry.name === '.git') continue;
      const child = dir ? `${dir}/${entry.name}` : entry.name;
      if (fs.existsSync(path.join(root, child, 'package.json'))) dirs.push(child);
      visit(child);
    }
  };
  visit('');
  return dirs;
}

function matchesGlob(pattern, dir) {
  const p = pattern.split('/');
  const d = dir.split('/');
  const match = (i, j) => {
    if (i === p.length) return j === d.length;
    if (p[i] === '**') {
      for (let k = j; k <= d.length; k++) if (match(i + 1, k)) return true;
      return false;
    }
    const regex = new RegExp('^' + p[i].split('*').map((s) => s.replace(/[.+?^${}()|[\]\\]/g, '\\$&')).join('[^/]*') + '$');
    return j < d.length && regex.test(d[j]) && match(i + 1, j + 1);
  };
  return match(0, 0);
}

function readJson(file) {
  try {
    return JSON.parse(fs.readFileSync(file, 'utf8'));
  } catch {
    return null;
  }
}

// ---------------------------------------------------------------- resolução pelo TypeScript

const optionsCache = new Map();

function compilerOptions(root, importerAbs) {
  let configFile = null;
  for (let dir = path.dirname(importerAbs); ; dir = path.dirname(dir)) {
    const candidate = path.join(dir, 'tsconfig.json');
    if (fs.existsSync(candidate)) {
      configFile = candidate;
      break;
    }
    if (dir === root || dir === path.dirname(dir)) break;
  }
  if (optionsCache.has(configFile)) return optionsCache.get(configFile);
  let options = {};
  if (configFile) {
    const read = ts.readConfigFile(configFile, ts.sys.readFile);
    // Erros (por exemplo um "extends" de pacote npm não instalado) são ignorados: só importam paths e baseUrl.
    options = ts.parseJsonConfigFileContent(read.config || {}, ts.sys, path.dirname(configFile), undefined, configFile).options;
  }
  options = {
    ...options,
    moduleResolution: ts.ModuleResolutionKind.Bundler,
    module: ts.ModuleKind.ESNext,
    allowImportingTsExtensions: true,
    noEmit: true,
    allowJs: false,
    resolveJsonModule: false,
  };
  optionsCache.set(configFile, options);
  return options;
}

function typeScriptTargets(root, importer, specifier) {
  const importerAbs = path.join(root, importer);
  const base = compilerOptions(root, importerAbs);
  const found = new Set();
  for (const environment of ENVIRONMENTS) {
    const options = { ...base, customConditions: [...(base.customConditions || []), ...environment] };
    const resolved = ts.resolveModuleName(specifier, importerAbs, options, ts.sys).resolvedModule;
    if (!resolved || !resolved.resolvedFileName) continue;
    const relative = path.relative(root, fs.realpathSync(resolved.resolvedFileName)).split(path.sep).join('/');
    if (!relative.startsWith('..') && !relative.includes('node_modules/') && /\.tsx?$/.test(relative)) {
      found.add(relative);
    }
  }
  return found;
}

// ---------------------------------------------------------------- comparação

function compare(root, lines) {
  const counts = new Map();
  const examples = new Map();
  for (const line of lines) {
    const [importer, specifier, outcome, targetsText = ''] = line.split('\t');
    const java = new Set(targetsText.split(',').filter(Boolean));
    const typescript = typeScriptTargets(root, importer, specifier);
    let category;
    if (outcome === 'RESOLVED' || outcome === 'EXCLUDED_TARGET') {
      if (sameSet(java, typescript)) category = 'igual';
      else if (typescript.size === 0) category = 'só o Java resolveu';
      else if ([...java].every((t) => typescript.has(t))) category = 'Java tem menos alvos';
      else if ([...typescript].every((t) => java.has(t))) category = 'Java tem mais alvos';
      else category = 'alvos diferentes';
    } else {
      category = typescript.size === 0 ? `nenhum dos dois achou arquivo (${outcome})` : `só o TypeScript resolveu (Java: ${outcome})`;
    }
    counts.set(category, (counts.get(category) || 0) + 1);
    if (!examples.has(category)) examples.set(category, []);
    if (examples.get(category).length < 10) {
      examples.get(category).push({ importer, specifier, java: [...java], typescript: [...typescript] });
    }
  }

  const total = lines.length;
  console.log(`Imports comparados: ${total}`);
  for (const [category, count] of [...counts.entries()].sort((a, b) => b[1] - a[1])) {
    console.log(`${String(count).padStart(7)}  ${((100 * count) / total).toFixed(2).padStart(6)}%  ${category}`);
  }
  for (const [category, list] of examples) {
    if (category === 'igual' || category.startsWith('nenhum')) continue;
    console.log(`\n== ${category}`);
    for (const e of list) {
      console.log(`  ${e.importer}  '${e.specifier}'`);
      console.log(`     Java:       ${JSON.stringify(e.java)}`);
      console.log(`     TypeScript: ${JSON.stringify(e.typescript)}`);
    }
  }
}

function sameSet(a, b) {
  return a.size === b.size && [...a].every((x) => b.has(x));
}

main();
