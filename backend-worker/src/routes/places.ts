import { Hono } from "hono";
import { Env, PlaceSearchResponseDto, PlaceSuggestionDto } from "../types";

export const placesRoute = new Hono<{ Bindings: Env }>();

interface BuiltInAuPlace {
  id: string;
  titleZh: string;
  titleEn: string;
  subtitle: string;
  keywords: string[];
  lat: number;
  lng: number;
}

/**
 * 澳洲高频跨州与都市目的地内置词典：
 * 既提供中英双语零延迟兜底（如“黄金海岸”、“冲浪者天堂”、“猎人谷”），又在外部接口限流时保证核心导航不断流。
 */
const BUILT_IN_AU_PLACES: BuiltInAuPlace[] = [
  {
    id: "au_qld_gold_coast",
    titleZh: "黄金海岸 (Gold Coast)",
    titleEn: "Gold Coast",
    subtitle: "Gold Coast QLD, Australia",
    keywords: ["黄金海岸", "gold coast", "goldcoast", "qld", "gc"],
    lat: -28.0167,
    lng: 153.4,
  },
  {
    id: "au_qld_surfers_paradise",
    titleZh: "冲浪者天堂 (Surfers Paradise)",
    titleEn: "Surfers Paradise",
    subtitle: "Surfers Paradise, Gold Coast QLD 4217",
    keywords: ["冲浪者天堂", "surfers paradise", "黄金海岸市中心", "cavill"],
    lat: -28.0023,
    lng: 153.4145,
  },
  {
    id: "au_qld_brisbane",
    titleZh: "布里斯班 (Brisbane CBD)",
    titleEn: "Brisbane CBD",
    subtitle: "Brisbane City QLD 4000, Australia",
    keywords: ["布里斯班", "brisbane", "bne"],
    lat: -27.4705,
    lng: 153.026,
  },
  {
    id: "au_nsw_tweed_heads",
    titleZh: "特威德黑兹 (Tweed Heads 新昆州界)",
    titleEn: "Tweed Heads (NSW/QLD Border)",
    subtitle: "Tweed Heads NSW 2485, Australia",
    keywords: ["tweed heads", "特威德", "州界", "coolangatta"],
    lat: -28.1787,
    lng: 153.537,
  },
  {
    id: "au_nsw_byron_bay",
    titleZh: "拜伦湾 (Byron Bay)",
    titleEn: "Byron Bay",
    subtitle: "Byron Bay NSW 2481, Australia",
    keywords: ["拜伦湾", "byron bay", "byron"],
    lat: -28.6474,
    lng: 153.602,
  },
  {
    id: "au_nsw_ballina",
    titleZh: "巴利纳 (Ballina)",
    titleEn: "Ballina",
    subtitle: "Ballina NSW 2478, Australia",
    keywords: ["巴利纳", "ballina"],
    lat: -28.8628,
    lng: 153.5622,
  },
  {
    id: "au_nsw_coffs_harbour",
    titleZh: "科夫斯港 / 考夫斯港 (Coffs Harbour)",
    titleEn: "Coffs Harbour",
    subtitle: "Coffs Harbour NSW 2450, Australia",
    keywords: ["科夫斯港", "考夫斯港", "coffs harbour", "coffs", "大香蕉", "big banana"],
    lat: -30.2963,
    lng: 153.1157,
  },
  {
    id: "au_nsw_port_macquarie",
    titleZh: "麦考瑞港 (Port Macquarie)",
    titleEn: "Port Macquarie",
    subtitle: "Port Macquarie NSW 2444, Australia",
    keywords: ["麦考瑞港", "麦觉理港", "port macquarie"],
    lat: -31.4333,
    lng: 152.9,
  },
  {
    id: "au_nsw_taree",
    titleZh: "塔里 (Taree M1 中途镇)",
    titleEn: "Taree",
    subtitle: "Taree NSW 2430, Australia",
    keywords: ["塔里", "taree"],
    lat: -31.9004,
    lng: 152.4593,
  },
  {
    id: "au_nsw_newcastle",
    titleZh: "纽卡斯尔 (Newcastle)",
    titleEn: "Newcastle",
    subtitle: "Newcastle NSW 2300, Australia",
    keywords: ["纽卡斯尔", "纽卡素", "newcastle"],
    lat: -32.9283,
    lng: 151.7817,
  },
  {
    id: "au_nsw_port_stephens",
    titleZh: "史蒂芬斯港 (Nelson Bay / Port Stephens)",
    titleEn: "Nelson Bay (Port Stephens)",
    subtitle: "Nelson Bay NSW 2315, Australia",
    keywords: ["史蒂芬斯港", "斯蒂芬斯港", "port stephens", "nelson bay", "anna bay"],
    lat: -32.715,
    lng: 152.1511,
  },
  {
    id: "au_nsw_hunter_valley",
    titleZh: "猎人谷酒庄区 (Hunter Valley Pokolbin)",
    titleEn: "Hunter Valley (Pokolbin)",
    subtitle: "Pokolbin NSW 2320, Australia",
    keywords: ["猎人谷", "hunter valley", "pokolbin", "cessnock"],
    lat: -32.785,
    lng: 151.312,
  },
  {
    id: "au_nsw_gosford",
    titleZh: "中央海岸戈斯福德 (Gosford Central Coast)",
    titleEn: "Gosford (Central Coast)",
    subtitle: "Gosford NSW 2250, Australia",
    keywords: ["中央海岸", "戈斯福德", "gosford", "central coast", "wyong", "terrigal"],
    lat: -33.4269,
    lng: 151.342,
  },
  {
    id: "au_nsw_sydney_cbd",
    titleZh: "悉尼市中心 (Sydney CBD)",
    titleEn: "Sydney CBD",
    subtitle: "Sydney NSW 2000, Australia",
    keywords: ["悉尼", "悉尼市中心", "sydney", "sydney cbd", "歌剧院", "circular quay"],
    lat: -33.8688,
    lng: 151.2093,
  },
  {
    id: "au_nsw_sydney_airport",
    titleZh: "悉尼国际/国内机场 (Sydney Airport SYD)",
    titleEn: "Sydney Airport (SYD)",
    subtitle: "Mascot NSW 2020, Australia",
    keywords: ["悉尼机场", "机场", "sydney airport", "mascot", "syd"],
    lat: -33.9399,
    lng: 151.1753,
  },
  {
    id: "au_nsw_chatswood",
    titleZh: "车士活 (Chatswood)",
    titleEn: "Chatswood",
    subtitle: "Chatswood NSW 2067, Australia",
    keywords: ["车士活", "chatswood"],
    lat: -33.7969,
    lng: 151.1803,
  },
  {
    id: "au_nsw_hornsby",
    titleZh: "霍恩斯比 (Hornsby)",
    titleEn: "Hornsby",
    subtitle: "Hornsby NSW 2077, Australia",
    keywords: ["霍恩斯比", "hornsby"],
    lat: -33.7025,
    lng: 151.099,
  },
  {
    id: "au_nsw_parramatta",
    titleZh: "帕拉马塔 (Parramatta)",
    titleEn: "Parramatta",
    subtitle: "Parramatta NSW 2150, Australia",
    keywords: ["帕拉马塔", "parramatta"],
    lat: -33.8151,
    lng: 151.0011,
  },
  {
    id: "au_nsw_hurstville",
    titleZh: "好市围 (Hurstville)",
    titleEn: "Hurstville",
    subtitle: "Hurstville NSW 2220, Australia",
    keywords: ["好市围", "hurstville"],
    lat: -33.9667,
    lng: 151.1,
  },
  {
    id: "au_nsw_burwood",
    titleZh: "宝活 (Burwood)",
    titleEn: "Burwood",
    subtitle: "Burwood NSW 2134, Australia",
    keywords: ["宝活", "burwood"],
    lat: -33.8774,
    lng: 151.1037,
  },
  {
    id: "au_nsw_eastwood",
    titleZh: "伊士活 (Eastwood)",
    titleEn: "Eastwood",
    subtitle: "Eastwood NSW 2122, Australia",
    keywords: ["伊士活", "eastwood"],
    lat: -33.7915,
    lng: 151.0812,
  },
  {
    id: "au_nsw_blue_mountains",
    titleZh: "蓝山卡图巴 (Katoomba Blue Mountains)",
    titleEn: "Blue Mountains (Katoomba)",
    subtitle: "Katoomba NSW 2780, Australia",
    keywords: ["蓝山", "卡图巴", "blue mountains", "katoomba", "三姐妹峰"],
    lat: -33.7123,
    lng: 150.3119,
  },
  {
    id: "au_nsw_wollongong",
    titleZh: "卧龙岗 / 伍伦贡 (Wollongong)",
    titleEn: "Wollongong",
    subtitle: "Wollongong NSW 2500, Australia",
    keywords: ["卧龙岗", "伍伦贡", "wollongong", "kiama", "凯阿玛"],
    lat: -34.4278,
    lng: 150.8931,
  },
  {
    id: "au_act_canberra",
    titleZh: "堪培拉 (Canberra)",
    titleEn: "Canberra",
    subtitle: "Canberra ACT 2601, Australia",
    keywords: ["堪培拉", "canberra", "act"],
    lat: -35.2809,
    lng: 149.13,
  },
  {
    id: "au_nsw_jindabyne",
    titleZh: "金达拜恩雪山门户 (Jindabyne Snowy Mountains)",
    titleEn: "Jindabyne (Snowy Mountains)",
    subtitle: "Jindabyne NSW 2627, Australia",
    keywords: ["雪山", "金达拜恩", "jindabyne", "perisher", "thredbo", "snowy"],
    lat: -36.4152,
    lng: 148.6228,
  },
  {
    id: "au_vic_melbourne",
    titleZh: "墨尔本 (Melbourne CBD)",
    titleEn: "Melbourne CBD",
    subtitle: "Melbourne VIC 3000, Australia",
    keywords: ["墨尔本", "melbourne", "vic"],
    lat: -37.8136,
    lng: 144.9631,
  },
  {
    id: "au_sa_adelaide_cbd",
    titleZh: "阿德莱德市中心 (Adelaide CBD)",
    titleEn: "Adelaide CBD",
    subtitle: "Adelaide SA 5000, Australia",
    keywords: ["阿德莱德", "阿德", "adelaide", "adelaide cbd", "sa"],
    lat: -34.9285,
    lng: 138.6007,
  },
  {
    id: "au_sa_adelaide_airport",
    titleZh: "阿德莱德机场 (Adelaide Airport ADL)",
    titleEn: "Adelaide Airport (ADL)",
    subtitle: "Adelaide Airport SA 5950, Australia",
    keywords: ["阿德莱德机场", "adelaide airport", "adl"],
    lat: -34.945,
    lng: 138.5306,
  },
  {
    id: "au_sa_barossa_valley",
    titleZh: "巴罗萨谷酒庄区 (Barossa Valley / Tanunda)",
    titleEn: "Barossa Valley (Tanunda)",
    subtitle: "Tanunda SA 5352, Australia",
    keywords: ["巴罗萨", "巴罗莎", "巴罗萨谷", "barossa", "barossa valley", "tanunda", "nuriootpa"],
    lat: -34.5256,
    lng: 138.9602,
  },
  {
    id: "au_sa_mclaren_vale",
    titleZh: "麦拿伦谷 (McLaren Vale)",
    titleEn: "McLaren Vale",
    subtitle: "McLaren Vale SA 5171, Australia",
    keywords: ["麦拿伦谷", "迈拉伦维尔", "mclaren vale", "mclaren"],
    lat: -35.2194,
    lng: 138.5436,
  },
  {
    id: "au_sa_hahndorf",
    titleZh: "汉多夫德国村 (Hahndorf)",
    titleEn: "Hahndorf",
    subtitle: "Hahndorf SA 5245, Australia",
    keywords: ["汉多夫", "德国村", "hahndorf", "adelaide hills"],
    lat: -35.0289,
    lng: 138.8096,
  },
  {
    id: "au_sa_victor_harbor",
    titleZh: "维克多港 (Victor Harbor)",
    titleEn: "Victor Harbor",
    subtitle: "Victor Harbor SA 5211, Australia",
    keywords: ["维克多港", "维克托港", "victor harbor", "granite island"],
    lat: -35.5528,
    lng: 138.6214,
  },
  {
    id: "au_sa_murray_bridge",
    titleZh: "穆雷桥 (Murray Bridge)",
    titleEn: "Murray Bridge",
    subtitle: "Murray Bridge SA 5253, Australia",
    keywords: ["穆雷桥", "墨累桥", "murray bridge", "tailem bend"],
    lat: -35.1199,
    lng: 139.2747,
  },
  {
    id: "au_sa_mount_gambier",
    titleZh: "甘比尔山蓝湖 (Mount Gambier Blue Lake)",
    titleEn: "Mount Gambier",
    subtitle: "Mount Gambier SA 5290, Australia",
    keywords: ["甘比尔山", "蓝湖", "mount gambier", "mt gambier", "blue lake"],
    lat: -37.8284,
    lng: 140.7804,
  },
  {
    id: "au_sa_port_augusta",
    titleZh: "奥古斯塔港 (Port Augusta)",
    titleEn: "Port Augusta",
    subtitle: "Port Augusta SA 5700, Australia",
    keywords: ["奥古斯塔港", "port augusta"],
    lat: -32.4936,
    lng: 137.7628,
  },
  {
    id: "au_sa_glenelg",
    titleZh: "格雷尔海滩 (Glenelg Beach)",
    titleEn: "Glenelg",
    subtitle: "Glenelg SA 5045, Australia",
    keywords: ["格雷尔", "glenelg"],
    lat: -34.9806,
    lng: 138.5146,
  },
];

export function isWithinAustralia(lat: number, lng: number): boolean {
  return (
    Number.isFinite(lat) &&
    Number.isFinite(lng) &&
    lat >= -45.0 &&
    lat <= -9.0 &&
    lng >= 111.0 &&
    lng <= 155.0
  );
}

export function searchBuiltInAuPlaces(
  rawQuery: string,
  preferZh: boolean,
  limit = 6
): PlaceSuggestionDto[] {
  const q = rawQuery.trim().toLowerCase();
  if (!q) return [];

  const scored: Array<{ score: number; item: PlaceSuggestionDto }> = [];
  for (const p of BUILT_IN_AU_PLACES) {
    const titleZhLower = p.titleZh.toLowerCase();
    const titleEnLower = p.titleEn.toLowerCase();
    const subLower = p.subtitle.toLowerCase();

    let score = 0;
    if (p.keywords.some((k) => k === q) || titleEnLower === q) {
      score = 100;
    } else if (
      p.keywords.some((k) => k.startsWith(q) || q.includes(k)) ||
      titleZhLower.includes(q) ||
      titleEnLower.startsWith(q)
    ) {
      score = 80;
    } else if (titleEnLower.includes(q) || subLower.includes(q)) {
      score = 50;
    }

    if (score > 0) {
      scored.push({
        score,
        item: {
          id: p.id,
          title: preferZh ? p.titleZh : p.titleEn,
          subtitle: p.subtitle,
          lat: p.lat,
          lng: p.lng,
        },
      });
    }
  }

  return scored
    .sort((a, b) => b.score - a.score)
    .slice(0, limit)
    .map((s) => s.item);
}

/**
 * GET /v1/places/search?q=黄金海岸&lang=zh&lat=-33.86&lng=151.20
 * 澳洲地址与地名自动补全搜索（服务端保护 API Key + 24h 边缘缓存 + 三层自动降级兜底）。
 */
placesRoute.get("/search", async (c) => {
  const rawQ = (c.req.query("q") || "").trim();
  if (rawQ.length < 2) {
    return c.json<PlaceSearchResponseDto>({
      provider: "BUILT_IN_AU",
      results: [],
    });
  }

  const q = rawQ.slice(0, 100);
  const langParam = (c.req.query("lang") || "").toLowerCase();
  const hasCjk = /[\u4e00-\u9fff]/.test(q);
  const preferZh = hasCjk || langParam.startsWith("zh");

  const biasLat = Number(c.req.query("lat") ?? "NaN");
  const biasLng = Number(c.req.query("lng") ?? "NaN");
  const hasAuBias = isWithinAustralia(biasLat, biasLng);

  const cacheUrl = new URL("https://places-cache.au-phev.internal/v1/places/search");
  cacheUrl.searchParams.set("q", q.toLowerCase());
  cacheUrl.searchParams.set("lang", preferZh ? "zh" : "en");
  const cacheKey = new Request(cacheUrl.toString(), { method: "GET" });
  const edgeCache =
    typeof caches !== "undefined" && "default" in caches
      ? (caches as unknown as { default: Cache }).default
      : null;

  if (edgeCache) {
    const hit = await edgeCache.match(cacheKey).catch(() => null);
    if (hit) {
      return new Response(hit.body, hit);
    }
  }

  const builtInMatches = searchBuiltInAuPlaces(q, preferZh, 4);
  let externalResults: PlaceSuggestionDto[] = [];
  let provider: PlaceSearchResponseDto["provider"] = "BUILT_IN_AU";

  // 1. 优先尝试 Google Places API (New) Text Search（仅取 Basic 字段控制成本）
  const routingApiKey = (c.env.ROUTING_API_KEY || "").trim();
  if (routingApiKey) {
    try {
      const googleRes = await searchViaGooglePlaces(
        q,
        routingApiKey,
        preferZh,
        hasAuBias ? { lat: biasLat, lng: biasLng } : undefined
      );
      if (googleRes.length > 0) {
        externalResults = googleRes;
        provider = "GOOGLE_PLACES";
      }
    } catch (err) {
      console.warn("[placesRoute] Google Places fallback triggered:", err);
    }
  }

  // 2. 若 Google Places 未启用或无结果，自动降级至 OpenStreetMap Nominatim (锁定澳洲 countrycodes=au)
  if (externalResults.length === 0) {
    try {
      const osmRes = await searchViaNominatim(q, preferZh);
      if (osmRes.length > 0) {
        externalResults = osmRes;
        provider = "NOMINATIM";
      }
    } catch (err) {
      console.warn("[placesRoute] Nominatim fallback triggered:", err);
    }
  }

  // 3. 合并去重：若内置精准命中了中文高频地名（如“黄金海岸”），与外部街道级结果按距离 >1.5km 去重融合
  const merged = mergePlaceSuggestions(builtInMatches, externalResults, 7);
  const payload: PlaceSearchResponseDto = {
    provider: externalResults.length > 0 ? provider : "BUILT_IN_AU",
    results: merged,
  };

  const response = c.json(payload, 200, {
    "Cache-Control":
      merged.length > 0 ? "public, max-age=86400" : "public, max-age=120",
  });

  if (edgeCache && merged.length > 0) {
    try {
      c.executionCtx.waitUntil(edgeCache.put(cacheKey, response.clone()));
    } catch {
      // Node 测试环境下无 executionCtx 时安全忽略
    }
  }

  return response;
});

async function searchViaGooglePlaces(
  query: string,
  apiKey: string,
  preferZh: boolean,
  bias?: { lat: number; lng: number }
): Promise<PlaceSuggestionDto[]> {
  const body: Record<string, unknown> = {
    textQuery: query,
    regionCode: "AU",
    languageCode: preferZh ? "zh-CN" : "en-AU",
    maxResultCount: 6,
  };
  if (bias) {
    body.locationBias = {
      circle: {
        center: { latitude: bias.lat, longitude: bias.lng },
        radius: 50000.0,
      },
    };
  }

  const res = await fetch("https://places.googleapis.com/v1/places:searchText", {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
      "X-Goog-Api-Key": apiKey,
      "X-Goog-FieldMask":
        "places.id,places.displayName,places.formattedAddress,places.location",
    },
    body: JSON.stringify(body),
  });

  if (!res.ok) {
    throw new Error(`Google Places HTTP ${res.status}`);
  }

  const data = (await res.json()) as {
    places?: Array<{
      id?: string;
      displayName?: { text?: string };
      formattedAddress?: string;
      location?: { latitude?: number; longitude?: number };
    }>;
  };

  const out: PlaceSuggestionDto[] = [];
  for (const p of data.places ?? []) {
    const lat = p.location?.latitude;
    const lng = p.location?.longitude;
    if (
      typeof lat !== "number" ||
      typeof lng !== "number" ||
      !isWithinAustralia(lat, lng)
    ) {
      continue;
    }
    const title = (p.displayName?.text || p.formattedAddress || query).trim();
    const subtitle = (p.formattedAddress || "Australia").trim();
    out.push({
      id: p.id ? `gplace_${p.id}` : `gplace_${lat.toFixed(4)}_${lng.toFixed(4)}`,
      title,
      subtitle,
      lat: Number(lat.toFixed(6)),
      lng: Number(lng.toFixed(6)),
    });
  }
  return out;
}

async function searchViaNominatim(
  query: string,
  preferZh: boolean
): Promise<PlaceSuggestionDto[]> {
  const url = new URL("https://nominatim.openstreetmap.org/search");
  url.searchParams.set("format", "jsonv2");
  url.searchParams.set("countrycodes", "au");
  url.searchParams.set("limit", "6");
  url.searchParams.set("q", query);

  const res = await fetch(url.toString(), {
    headers: {
      Accept: "application/json",
      "Accept-Language": preferZh
        ? "zh-CN,zh;q=0.9,en-AU;q=0.8"
        : "en-AU,en;q=0.9",
      "User-Agent":
        "AU-PHEV-CoPilot-Worker/0.2 (+https://au-phev-copilot-worker.pcdogr.workers.dev)",
    },
  });

  if (!res.ok) {
    throw new Error(`Nominatim HTTP ${res.status}`);
  }

  const rows = (await res.json()) as Array<{
    place_id?: number | string;
    name?: string;
    display_name?: string;
    lat?: string | number;
    lon?: string | number;
  }>;

  const out: PlaceSuggestionDto[] = [];
  for (const r of rows ?? []) {
    const lat = Number(r.lat);
    const lng = Number(r.lon);
    if (!isWithinAustralia(lat, lng)) continue;

    const display = (r.display_name || "").trim();
    const parts = display
      .split(",")
      .map((s) => s.trim())
      .filter(Boolean);
    const title = (r.name || parts[0] || query).trim();
    const subtitle =
      parts.length > 1 ? parts.slice(1).join(", ") : display || "Australia";

    out.push({
      id: `osm_${r.place_id ?? `${lat.toFixed(4)}_${lng.toFixed(4)}`}`,
      title,
      subtitle,
      lat: Number(lat.toFixed(6)),
      lng: Number(lng.toFixed(6)),
    });
  }
  return out;
}

export function mergePlaceSuggestions(
  primary: PlaceSuggestionDto[],
  secondary: PlaceSuggestionDto[],
  maxItems = 7
): PlaceSuggestionDto[] {
  const result: PlaceSuggestionDto[] = [];
  const all = [...secondary, ...primary];

  // 若内置词典有精确匹配（例如输入“黄金海岸”），将内置首条置顶以保证最标准的澳洲中心坐标与双语标题
  const ordered =
    primary.length > 0
      ? [primary[0], ...secondary, ...primary.slice(1)]
      : all;

  for (const cand of ordered) {
    const isDuplicate = result.some(
      (existing) =>
        Math.abs(existing.lat - cand.lat) < 0.015 &&
        Math.abs(existing.lng - cand.lng) < 0.015
    );
    if (!isDuplicate) {
      result.push(cand);
      if (result.length >= maxItems) break;
    }
  }
  return result;
}
