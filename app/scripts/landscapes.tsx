import React from 'react';
import { renderToStaticMarkup } from 'react-dom/server';
import sharp from 'sharp';
import type { Plugin } from 'vite';

// Shared, local artwork for the five rest settings. Keep the brightest details
// on the right so text and controls can use the darker part of the picture.
const palettes = [
  ['#133D38', '#387C68', '#9CCAA0', '#669F80', '#326E60', '#15504A', '#0B3634', '#FFEFBD'],
  ['#103A50', '#387D90', '#ABDBD4', '#649DAA', '#2E798C', '#1D5D73', '#103E56', '#FFF1C7'],
  ['#263951', '#637D93', '#D6CED2', '#91A6AF', '#57758A', '#334D67', '#202F49', '#FAEED4'],
  ['#4C324A', '#975F76', '#F6B3A4', '#C58090', '#9C657D', '#724664', '#452C46', '#FFE2C2'],
  ['#55343E', '#BF6851', '#FFCF80', '#DC8660', '#A94F4B', '#703744', '#432737', '#FFE0A3'],
] as const;

function Pine({ x, y, size }: { x: number; y: number; size: number }) {
  return (
    <path transform={`translate(${x} ${y}) scale(${size})`}
      d="M0 0l-6 17 3-1-7 15 5-2-9 17 6-2-10 17 16-3v8h4v-8l16 3-10-17 6 2-9-17 5 2-7-15 3 1Z" />
  );
}

function Hills({ colors, mountains }: { colors: typeof palettes[number]; mountains: boolean }) {
  return (
    <>
      {mountains ? <>
        <path fill={colors[3]} d="M0 119 68 77 100 88 151 51 196 87 250 30 320 103 365 83 400 110V220H0Z" />
        <path fill="#FFF8E9" opacity=".78" d="m201 82 49-52 40 42-28-15 3 10-18-20-11 19-4-5Zm-84-6 34-25 23 19-23-9-13 9 1-6Z" />
        <path fill={colors[4]} d="M0 144 74 113 116 129 192 84 256 131 335 85 400 107V220H0Z" />
      </> : <>
        <path fill={colors[3]} d="M0 121Q47 84 99 95T198 88Q224 79 249 86T310 84Q346 73 400 82V220H0Z" />
        <path fill={colors[4]} d="M0 105Q49 86 110 111T217 103Q260 86 311 106T400 97V220H0Z" />
      </>}
      <path fill={colors[5]} d="M0 119Q75 109 122 127C195 154 230 105 307 117Q350 115 400 91V220H0Z" />
      <path fill={colors[6]} d="M0 136Q51 118 143 146T290 140Q341 119 400 119V220H0Z" />
    </>
  );
}

function Water({ colors, sunset }: { colors: typeof palettes[number]; sunset: boolean }) {
  return (
    <>
      <path d="M0 99 109 85 137 90 213 86 269 93 339 91 400 78V220H0Z" fill={colors[3]} />
      <path d="M0 99H400V220H0Z" fill={colors[4]} />
      <g stroke={colors[7]} strokeLinecap="round" opacity=".65">
        <path strokeWidth="2" d="M292 101h46m-35 4h17m-23 4h37m-52 5h27m8 2h9m-24 5h26m9 3h7m-62 3h34m-16 5h41m-64 6h23m14 4h17" />
        <path d="M75 113h29m8 2h9m45 15h23m36-20h13m127 3h23m-288 24h15" />
      </g>
      {!sunset && <g fill={colors[7]}>
        <path d="M251 118v-36l-24 36Zm3-23v23h12Z" />
        <path d="M225 121h46l-8 6h-30Z" fill={colors[6]} />
      </g>}
      <path d="M0 142Q83 119 181 150T400 135V220H0Z" fill={colors[5]} />
      <path d="M0 160Q103 134 228 175T400 158V220H0Z" fill={colors[6]} />
      <path d="M0 164Q88 138 186 166M232 157q96 4 170-20" fill="none" stroke={colors[2]} opacity=".45" />
    </>
  );
}

function Garden() {
  return <>
    {[[367, 134, 1], [332, 147, 0.72], [296, 159, 0.7], [40, 140, 1.1], [88, 166, 0.58]].map(([x, y, scale]) =>
      <g key={x} transform={`translate(${x} ${y}) scale(${scale})`}>
        <path d="M0 60Q12 19 2-21" stroke="#332E41" strokeWidth="3" fill="none" />
        <path d="M7 23Q-20 17-22 0Q1 0 7 23M7 13Q13-13 34-11Q27 8 7 13" fill="#4B354B" />
        <g transform="translate(2 -22)">
          {[0, 72, 144, 216, 288].map(a => <ellipse key={a} transform={`rotate(${a})`} cy="-8" rx="6.5" ry="9" fill="#FBC9BE" />)}
          <circle r="4" fill="#EFA152" />
        </g>
      </g>)}
  </>;
}

function LandscapeArt({ theme, home }: { theme: number; home?: boolean }) {
  const c = palettes[theme];
  const water = theme === 1 || theme === 4;
  return (
    <svg width="1440" height="720" viewBox="0 0 400 200" xmlns="http://www.w3.org/2000/svg">
      <defs>
        <linearGradient id="sky" x1="0" y1="0" x2=".72" y2=".76">
          <stop stopColor={c[0]} /><stop offset=".54" stopColor={c[1]} /><stop offset="1" stopColor={c[2]} />
        </linearGradient>
        <radialGradient id="light">
          <stop stopColor={c[7]} stopOpacity=".4" /><stop offset="1" stopColor={c[7]} stopOpacity="0" />
        </radialGradient>
        {home && <>
          <linearGradient id="caption" x1="0" y1=".412" x2="1" y2=".588">
            <stop stopColor="#0c4036" stopOpacity=".93" />
            <stop offset=".38" stopColor="#103e33" stopOpacity=".74" />
            <stop offset=".79" stopColor="#103e33" stopOpacity="0" />
          </linearGradient>
          <linearGradient id="base" x1="0" y1="1" x2="0" y2=".46">
            <stop stopColor="#0b302b" stopOpacity=".79" />
            <stop offset="1" stopColor="#0b302b" stopOpacity="0" />
          </linearGradient>
        </>}
      </defs>
      <path fill="url(#sky)" d="M0 0H400V200H0Z" />
      <g transform={`translate(310 ${theme === 4 ? 77 : 58})`}>
        <circle r="90" fill="url(#light)" />
        <circle r={theme === 4 ? 36 : 24} fill={c[7]} />
      </g>
      <g fill="none" stroke={c[7]} strokeLinecap="round">
        <path d="M308 67h49m-29 6h47M85 54h124m-40 6h65" strokeWidth="2" opacity=".35" />
        <path d="M229 34q7-1 11 5 2-7 9-9m4 16q5-1 9 4 1-6 8-8m-62-2q4 0 6 3 2-4 6-5" strokeWidth="1.7" />
      </g>
      {water ? <Water colors={c} sunset={theme === 4} /> : <Hills colors={c} mountains={theme === 2} />}
      {theme === 3 && <Garden />}
      {theme === 0 && <>
        <g fill={c[5]}>
          {[[225,92,.39],[239,87,.5],[254,97,.36],[317,91,.42],[332,81,.56],[352,74,.75],[341,97,.32],[389,59,.9]].map(([x,y,size]) =>
            <Pine key={x} x={x} y={y} size={size} />)}
        </g>
        <g fill={c[6]}>
          {[[22,69,1.3],[46,87,.9],[68,110,.5],[281,118,.58],[298,97,.88],[320,107,.66],[345,83,1.08],[372,44,1.54],[397,76,1.07]].map(([x,y,size]) =>
            <Pine key={x} x={x} y={y} size={size} />)}
        </g>
        <path fill={c[2]} opacity=".55" d="M236 137c48 14-27 15-17 23s80 11 84 40h-59c-4-26-57-28-41-41 8-7 61-9 33-22Z" />
      </>}
      {home && <>
        <path fill="url(#base)" d="M0 0H400V200H0Z" />
        <path fill="url(#caption)" d="M0 0H400V200H0Z" />
      </>}
    </svg>
  );
}

// Render once at build time. Inline paths and gradients stalled the first
// Android WebView frame on older software renderers. The picker uses smaller
// copies of the same artwork so viewing five themes costs less decoded memory.
async function renderScene(theme: number, small: boolean) {
  const svg = renderToStaticMarkup(<LandscapeArt theme={theme} />);
  return sharp(Buffer.from(svg)).resize(small ? 560 : 1440).webp({ lossless: true }).toBuffer();
}

export function landscapes(): Plugin {
  // The home illustration never changes themes. Bake both caption gradients
  // into it to avoid compositing extra layers on every WebView repaint.
  const home = (width: number) => sharp(Buffer.from(renderToStaticMarkup(<LandscapeArt theme={0} home />)))
    .resize(width).webp({ lossless: true }).toBuffer();
  return {
    name: 'flowbreak-landscapes',
    async generateBundle() {
      for (const width of [800, 1440]) {
        this.emitFile({ type: 'asset', fileName: `scenes/home-${width}.webp`, source: await home(width) });
      }
      for (let theme = 0; theme < palettes.length; theme++) {
        for (const small of [false, true]) {
          const fileName = `scenes/${theme}${small ? '-small' : ''}.webp`;
          this.emitFile({ type: 'asset', fileName, source: await renderScene(theme, small) });
        }
      }
    },
    configureServer(server) {
      server.middlewares.use(async (req, res, next) => {
        const path = req.url?.split('?')[0] ?? '';
        const image = /^\/scenes\/(\d+)(-small)?\.webp$/.exec(path);
        const header = /^\/scenes\/home-(800|1440)\.webp$/.exec(path);
        if (!header && (!image || !palettes[Number(image[1])])) return next();
        try {
          const data = header ? await home(Number(header[1])) : await renderScene(Number(image![1]), Boolean(image![2]));
          res.setHeader('Content-Type', 'image/webp');
          res.end(data);
        } catch (error) { next(error); }
      });
    },
  };
}
