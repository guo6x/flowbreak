import { transform } from 'lightningcss';
import postcss from 'postcss';
import type { Plugin } from 'vite';

// WebView 83 (stock Android 11) drops @layer and WebView 101 lacks dvh.
// Keep Tailwind's normal cascade untouched on current engines. Build the
// fallback from the same ordered, resolved CSS, never a second hand-written UI.
export function compatibleCss(css: string) {
  const root = postcss.parse(css);
  root.walkAtRules('layer', layer => {
    if (layer.params === 'properties') {
      // Tailwind wraps its variable defaults in a browser-specific feature test.
      // This sheet is only used where @property support cannot be assumed.
      layer.walkAtRules('supports', rule => { rule.replaceWith(...rule.nodes); });
    }
    if (layer.nodes) layer.replaceWith(...layer.nodes);
    else layer.remove();
  });
  root.walkAtRules('property', rule => { rule.remove(); });
  root.walkRules(rule => {
    if (/^:where\(\..+:not\(:last-child\)\)$/.test(rule.selector)) {
      rule.selector = rule.selector.slice(7, -1);
    }
    if (rule.selector === '*,:before,:after,::backdrop') rule.selector = '*,:before,:after';
    if (rule.selector === ':root,:host') rule.selector = ':root';
    if (rule.selector === ':focus-visible') rule.selector = ':focus';
  });
  root.walkDecls(decl => {
    const { prop, value } = decl;
    // With env() Chrome defers validation of the entire expression. An
    // unsupported dvh then invalidates even a preceding vh fallback.
    if (value.includes('dvh')) decl.value = value.replace(/dvh/g, 'vh');
    if (prop === '--tw-gradient-position') decl.value = value.replace(' in oklab', '');
    if (prop === 'inset' || prop === 'inset-inline') {
      for (const side of prop === 'inset' ? ['top', 'bottom', 'left', 'right'] : ['left', 'right']) {
        decl.cloneBefore({ prop: side });
      }
    }
    if (prop === 'rotate') decl.replaceWith({ prop: 'transform', value: 'rotate(' + value + ')' });
    if (prop === 'translate') {
      decl.replaceWith({ prop: 'transform', value: 'translate(var(--tw-translate-x,0),var(--tw-translate-y,0))' });
    }
    const logical = /^(padding|margin)-(block|inline)$/.exec(prop);
    if (logical) {
      for (const side of logical[2] === 'block' ? ['top', 'bottom'] : ['left', 'right']) {
        decl.cloneBefore({ prop: logical[1] + '-' + side });
      }
    }
  });
  // WebView 83 accepts gap in Grid only. Never add spacing to Grid or to
  // devices with native flex gap. Detection is done on the actual layout.
  const gaps: string[] = [];
  root.walkRules(/^\.gap-(?:[xy]-)?[0-9]/, rule => {
    const gap = rule.nodes.find(d => d.type === 'decl' && ['gap', 'column-gap', 'row-gap'].includes(d.prop));
    if (gap?.type !== 'decl') return;
    const sel = '.no-flex-gap ' + rule.selector;
    if (gap.prop !== 'row-gap') {
      gaps.push(sel + '.flex:not(.flex-col)>*+*,' + sel + '.inline-flex>*+*{margin-left:' + gap.value + '}');
    }
    if (gap.prop !== 'column-gap') gaps.push(sel + '.flex-col>*+*{margin-top:' + gap.value + '}');
  });
  return transform({
    code: Buffer.from(root.toString() + gaps.join('')),
    filename: 'webview.css',
    targets: { chrome: 83 << 16 },
    minify: true,
  }).code.toString();
}

export function webviewStyles(): Plugin {
  return {
    name: 'flowbreak-older-webview',
    apply: 'build',
    enforce: 'post',
    generateBundle(_, bundle) {
      const entry = Object.values(bundle).find(f => /^assets\/index-.*\.css$/.test(f.fileName));
      if (entry?.type !== 'asset') this.error('Missing app stylesheet');
      this.emitFile({ type: 'asset', fileName: 'webview.css', source: compatibleCss(entry.source.toString()) });
    },
  };
}
