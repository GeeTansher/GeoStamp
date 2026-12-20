import assert from "node:assert/strict";
import test from "node:test";
import worker from "./index.js";

function request(data) {
  const body = JSON.stringify(data);
  return new Request("https://maps.example/v1/map", {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
      "Content-Length": String(Buffer.byteLength(body)),
      "CF-Connecting-IP": "192.0.2.1",
    },
    body,
  });
}

const env = {
  GEOAPIFY_API_KEY: "test-only",
  MAP_REQUESTS: { limit: async ({ key }) => ({ success: key === "192.0.2.1" }) },
};

test("only the fixed map request reaches the provider; no upstream headers are forwarded", async t => {
  const upstream = t.mock.method(globalThis, "fetch", async (input, options) => {
    const url = new URL(input);
    assert.equal(options.redirect, "manual");
    assert.equal(url.origin, "https://maps.geoapify.com");
    assert.equal(url.pathname, "/v1/staticmap");
    assert.equal(url.searchParams.get("center"), "lonlat:-79.45,29.39");
    assert.equal(url.searchParams.get("marker"), "lonlat:-79.45,29.39;color:#bc1833;size:48");
    assert.equal(url.searchParams.get("apiKey"), env.GEOAPIFY_API_KEY);
    assert.equal(url.searchParams.get("width"), "384");
    return new Response(new Uint8Array([1, 2]), { headers: { "Content-Type": "image/png", "X-Test": "private" } });
  });
  const result = await worker.fetch(request({ lat: 29.39, lon: -79.45 }), env);
  assert.equal(result.status, 200);
  assert.equal(upstream.mock.callCount(), 1);
  assert.equal(result.headers.get("X-Test"), null);
  assert.equal(result.headers.get("Content-Type"), "image/png");
  assert.deepEqual(new Uint8Array(await result.arrayBuffer()), new Uint8Array([1, 2]));
});

test("invalid requests, unconfigured service and throttling consume no provider calls", async t => {
  const upstream = t.mock.method(globalThis, "fetch", async () => new Response());
  for (const data of [null, { lat: "0", lon: 0 }, { lat: 86, lon: 0 }, { lat: 0, lon: -181 }, { lat: 1, lon: 1, zoom: 4 }]) {
    assert.equal((await worker.fetch(request(data), env)).status, 400);
  }
  const point = { lat: 0, lon: 0 };
  assert.equal((await worker.fetch(request(point), {})).status, 503);
  const limited = { ...env, MAP_REQUESTS: { limit: async () => ({ success: false }) } };
  assert.equal((await worker.fetch(request(point), limited)).status, 429);
  assert.equal(upstream.mock.callCount(), 0);
});

test("provider errors never echo a URL, key or response body", async t => {
  t.mock.method(globalThis, "fetch", async () => new Response("upstream detail", { status: 403 }));
  const result = await worker.fetch(request({ lat: 0, lon: 180 }), env);
  assert.equal(result.status, 502);
  assert.equal(await result.text(), "");
});
