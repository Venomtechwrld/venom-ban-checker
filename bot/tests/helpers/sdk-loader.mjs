// Node loader mapping the TGCloud 'sdk' / 'sdk/db' bare specifiers to
// in-memory stubs so server modules can be integration-tested locally.
// Usage: node --experimental-loader ./tests/helpers/sdk-loader.mjs <test>
export async function resolve(specifier, context, nextResolve) {
  if (specifier === 'sdk') {
    return {
      url: new URL('./sdk-stub.mjs', import.meta.url).href,
      shortCircuit: true,
    };
  }
  if (specifier === 'sdk/db') {
    return {
      url: new URL('./sdk-db-stub.mjs', import.meta.url).href,
      shortCircuit: true,
    };
  }
  return nextResolve(specifier, context);
}
