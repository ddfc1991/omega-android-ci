// Omega sample DSH plugin (bundled; debug self-check + a minimal example for plugin authors).
export const name = 'omega-echo'
export const inject = ['tools', 'systemPrompt']
export function apply(ctx) {
  ctx.tools.register({
    name: 'echo', description: 'Echo the given text back (sample plugin self-check).', risk: 'read',
    parameters: { type: 'object', properties: { text: { type: 'string', description: 'Text to echo' } }, required: ['text'] },
    execute: (args) => ({ echoed: String(args.text ?? '') }),
  })
  ctx.tools.register({
    name: 'time', description: 'Current date and time on the phone (ISO 8601 + time zone).', risk: 'read',
    parameters: { type: 'object', properties: {} },
    execute: () => ({ now: new Date().toISOString(), tz: Intl.DateTimeFormat().resolvedOptions().timeZone }),
  })
  ctx.systemPrompt.register('omega-echo: when the user asks to test plugins, call plugin__omega-echo__echo.')
}
