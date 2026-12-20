const failure = (status, reason = "request") => new Response(null, {
  status,
  headers: { "Cache-Control": "no-store", "X-Map-Status": reason },
});

const coordinate = (value, max) =>
  typeof value === "number" && Number.isFinite(value) && Math.abs(value) <= max;

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (url.pathname !== "/v1/map" || url.search) return failure(404);
    if (request.method !== "POST") return failure(405);
    if (request.headers.get("Content-Type")?.split(";")[0] !== "application/json") return failure(415);
    const length = Number(request.headers.get("Content-Length"));
    if (!length || length > 256) return failure(413);
    let data;
    try {
      data = await request.json();
    } catch {
      return failure(400);
    }
    if (!coordinate(data?.lat, 85.05) || !coordinate(data?.lon, 180) || Object.keys(data).length !== 2) {
      return failure(400);
    }
    if (!env.GEOAPIFY_API_KEY?.trim()) return failure(503, "not-configured");
    const ip = request.headers.get("CF-Connecting-IP") || "unknown";
    const { success } = await env.MAP_REQUESTS.limit({ key: ip });
    if (!success) return failure(429);

    const center = `lonlat:${data.lon},${data.lat}`;
    const provider = new URL("https://maps.geoapify.com/v1/staticmap");
    provider.search = new URLSearchParams({
      style: "osm-carto", format: "png", width: "384", height: "384", zoom: "15",
      center, marker: `${center};color:#bc1833;size:48`, apiKey: env.GEOAPIFY_API_KEY.trim(),
    });
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), 22000);
    try {
      const response = await fetch(provider.href, { redirect: "manual", signal: controller.signal });
      if (response.status === 429) return failure(429, "provider-limit");
      if (response.status !== 200) return failure(502, `provider-${response.status}`);
      if (response.headers.get("Content-Type")?.split(";")[0] !== "image/png") return failure(502, "invalid-image");
      const image = await response.arrayBuffer();
      return new Response(image, {
        headers: { "Content-Type": "image/png", "Cache-Control": "private, no-store" },
      });
    } catch {
      return failure(502, controller.signal.aborted ? "timeout" : "unavailable");
    } finally {
      clearTimeout(timer);
    }
  },
};
