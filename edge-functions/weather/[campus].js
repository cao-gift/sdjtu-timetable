const CAMPUSES = {
  wuyingshan: { lat: 36.69, lon: 116.98 },
  changqing:  { lat: 36.54, lon: 116.80 },
  weihai:     { lat: 37.53, lon: 122.07 },
};

const UPSTREAM_TIMEOUT_MS = 8000;

function jsonResponse(body, status, extraHeaders) {
  return new Response(body, {
    status,
    headers: {
      'Content-Type': 'application/json; charset=utf-8',
      'Access-Control-Allow-Origin': '*',
      ...extraHeaders,
    },
  });
}

export async function onRequestGet(context) {
  const raw = String((context && context.params && context.params.campus) || '').trim().toLowerCase();
  const id = raw.replace(/\.json$/i, '');
  const campus = CAMPUSES[id];
  if (!campus) {
    return jsonResponse(JSON.stringify({ error: 'unknown campus' }), 404, {
      'Cache-Control': 'no-store',
    });
  }

  const upstream =
    `https://api.open-meteo.com/v1/forecast?latitude=${campus.lat.toFixed(2)}&longitude=${campus.lon.toFixed(2)}` +
    '&hourly=precipitation_probability,precipitation&forecast_days=7&timezone=Asia/Shanghai';

  const controller = typeof AbortController !== 'undefined' ? new AbortController() : null;
  const timer = controller ? setTimeout(() => controller.abort(), UPSTREAM_TIMEOUT_MS) : null;

  try {
    const resp = await fetch(upstream, {
      headers: { Accept: 'application/json' },
      signal: controller ? controller.signal : undefined,
    });
    if (!resp.ok) {
      return jsonResponse(JSON.stringify({ error: 'upstream status ' + resp.status }), 502, {
        'Cache-Control': 'no-store',
      });
    }

    const text = await resp.text();
    let parsed;
    try {
      parsed = JSON.parse(text);
    } catch (_) {
      return jsonResponse(JSON.stringify({ error: 'invalid upstream json' }), 502, {
        'Cache-Control': 'no-store',
      });
    }

    const times = parsed && parsed.hourly && parsed.hourly.time;
    if (!Array.isArray(times) || times.length === 0) {
      return jsonResponse(JSON.stringify({ error: 'incomplete upstream payload' }), 502, {
        'Cache-Control': 'no-store',
      });
    }

    return jsonResponse(text, 200, {
      'Cache-Control': 'public, max-age=1800, s-maxage=3600',
    });
  } catch (_) {
    return jsonResponse(JSON.stringify({ error: 'upstream fetch failed' }), 502, {
      'Cache-Control': 'no-store',
    });
  } finally {
    if (timer !== null) clearTimeout(timer);
  }
}
