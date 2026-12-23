import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { Minus, Plus, RotateCcw, Route } from 'lucide-react';
import { RoadPolyline, RoadTier, loadMajorRoadsForRoute } from '../data/majorRoads';
import { snapPointToRoute } from '../domain/addressImport';
import { ComputedSpotSchedule, FeasibilityRating, RoutePoint } from '../domain/models';
import { formatDistance } from '../domain/formatters';

interface CourseMapProps {
  routePoints: RoutePoint[];
  schedule: ComputedSpotSchedule[];
  runnerPosition: RoutePoint | null;
  useMiles: boolean;
  selectedSpotId: string | null;
  onSelectSpot: (spotId: string) => void;
  onLongPressRoute?: (point: RoutePoint) => void;
  className?: string;
}

interface ViewportTransform {
  zoom: number;
  panX: number;
  panY: number;
}

interface Bounds {
  minLat: number;
  maxLat: number;
  minLng: number;
  maxLng: number;
}

const FEASIBILITY_COLORS: Record<FeasibilityRating, string> = {
  COMFORTABLE: '#2D5A43',
  TIGHT: '#C98A2C',
  AT_RISK: '#B3261E',
};

const ROAD_STYLE: Record<RoadTier, { colorLight: string; colorDark: string; width: number }> = {
  MOTORWAY: { colorLight: 'rgba(132, 118, 102, 0.44)', colorDark: 'rgba(160, 146, 130, 0.38)', width: 2.2 },
  TRUNK: { colorLight: 'rgba(142, 128, 112, 0.38)', colorDark: 'rgba(155, 142, 128, 0.32)', width: 1.7 },
  PRIMARY: { colorLight: 'rgba(152, 140, 124, 0.30)', colorDark: 'rgba(148, 138, 124, 0.25)', width: 1.25 },
  SECONDARY: { colorLight: 'rgba(165, 154, 140, 0.25)', colorDark: 'rgba(140, 130, 118, 0.20)', width: 0.95 },
  TERTIARY: { colorLight: 'rgba(170, 160, 146, 0.18)', colorDark: 'rgba(136, 126, 116, 0.14)', width: 0.7 },
};

function computeBounds(routePoints: RoutePoint[], schedule: ComputedSpotSchedule[]): Bounds {
  let minLat = Infinity;
  let maxLat = -Infinity;
  let minLng = Infinity;
  let maxLng = -Infinity;

  const include = (lat: number, lng: number) => {
    if (lat < minLat) minLat = lat;
    if (lat > maxLat) maxLat = lat;
    if (lng < minLng) minLng = lng;
    if (lng > maxLng) maxLng = lng;
  };

  routePoints.forEach((p) => include(p.lat, p.lng));
  schedule.forEach((s) => include(s.spot.latitude, s.spot.longitude));

  if (!Number.isFinite(minLat)) {
    return { minLat: 42.22, maxLat: 42.36, minLng: -71.53, maxLng: -71.07 };
  }

  const latSpan = Math.max(maxLat - minLat, 0.01);
  const lngSpan = Math.max(maxLng - minLng, 0.01);
  return {
    minLat: minLat - latSpan * 0.14,
    maxLat: maxLat + latSpan * 0.14,
    minLng: minLng - lngSpan * 0.14,
    maxLng: maxLng + lngSpan * 0.14,
  };
}

export const CourseMap: React.FC<CourseMapProps> = ({
  routePoints,
  schedule,
  runnerPosition,
  useMiles,
  selectedSpotId,
  onSelectSpot,
  onLongPressRoute,
  className = '',
}) => {
  const containerRef = useRef<HTMLDivElement>(null);
  const baseCanvasRef = useRef<HTMLCanvasElement>(null);
  const progressCanvasRef = useRef<HTMLCanvasElement>(null);
  const pulseCanvasRef = useRef<HTMLCanvasElement>(null);

  const [visible, setVisible] = useState(false);
  const [size, setSize] = useState({ width: 320, height: 320 });
  const [transform, setTransform] = useState<ViewportTransform>({ zoom: 1, panX: 0, panY: 0 });
  const [showRoads, setShowRoads] = useState(true);
  const [roads, setRoads] = useState<RoadPolyline[]>([]);
  const [isDark, setIsDark] = useState(
    () => typeof window !== 'undefined' && window.matchMedia?.('(prefers-color-scheme: dark)').matches,
  );

  const bounds = useMemo(() => computeBounds(routePoints, schedule), [routePoints, schedule]);

  // Listen for OS color-scheme switches
  useEffect(() => {
    const mq = window.matchMedia?.('(prefers-color-scheme: dark)');
    if (!mq) return;
    const onChange = (e: MediaQueryListEvent) => setIsDark(e.matches);
    mq.addEventListener('change', onChange);
    return () => mq.removeEventListener('change', onChange);
  }, []);

  // Resize observer
  useEffect(() => {
    const el = containerRef.current;
    if (!el) return;
    const update = () => {
      const rect = el.getBoundingClientRect();
      const shown = rect.width > 0 && rect.height > 0;
      setVisible(shown);
      if (shown) {
        setSize({ width: rect.width, height: rect.height });
      }
    };
    update();
    const ro = new ResizeObserver(update);
    ro.observe(el);
    return () => ro.disconnect();
  }, []);

  // Fetch regional OSM major roads (cached 14 days in localStorage)
  useEffect(() => {
    if (!visible || !showRoads) return;
    const controller = new AbortController();
    loadMajorRoadsForRoute(routePoints, controller.signal).then(loaded => {
      if (!controller.signal.aborted) setRoads(loaded);
    });
    return () => controller.abort();
  }, [routePoints, visible, showRoads]);

  // Reset pan/zoom when course changes
  useEffect(() => {
    setTransform({ zoom: 1, panX: 0, panY: 0 });
  }, [bounds.minLat, bounds.maxLat, bounds.minLng, bounds.maxLng]);

  const project = useCallback(
    (lat: number, lng: number, tf: ViewportTransform = transform): [number, number] => {
      const pad = 28;
      const drawW = Math.max(10, size.width - pad * 2);
      const drawH = Math.max(10, size.height - pad * 2);

      const midLatRad = (((bounds.minLat + bounds.maxLat) / 2) * Math.PI) / 180;
      const lngScale = Math.cos(midLatRad);

      const worldW = (bounds.maxLng - bounds.minLng) * lngScale;
      const worldH = bounds.maxLat - bounds.minLat;
      const scale = Math.min(drawW / Math.max(worldW, 1e-6), drawH / Math.max(worldH, 1e-6));

      const contentW = worldW * scale;
      const contentH = worldH * scale;
      const offsetX = pad + (drawW - contentW) / 2;
      const offsetY = pad + (drawH - contentH) / 2;

      const baseX = offsetX + (lng - bounds.minLng) * lngScale * scale;
      const baseY = offsetY + (bounds.maxLat - lat) * scale;

      const cx = size.width / 2;
      const cy = size.height / 2;
      const x = (baseX - cx) * tf.zoom + cx + tf.panX;
      const y = (baseY - cy) * tf.zoom + cy + tf.panY;
      return [x, y];
    },
    [bounds.minLat, bounds.maxLat, bounds.minLng, bounds.maxLng, size.height, size.width, transform],
  );

  // Resize backing buffers only when dimensions change, never on clock ticks.
  useEffect(() => {
    if (!visible) return;
    const dpr = Math.min(window.devicePixelRatio || 1, 2);
    const width = Math.round(size.width * dpr);
    const height = Math.round(size.height * dpr);
    for (const canvas of [baseCanvasRef.current, progressCanvasRef.current, pulseCanvasRef.current]) {
      if (!canvas) continue;
      if (canvas.width !== width) canvas.width = width;
      if (canvas.height !== height) canvas.height = height;
    }
  }, [visible, size]);

  // Roads and route geometry stay fixed as the runner advances.
  useEffect(() => {
    const canvas = baseCanvasRef.current;
    if (!visible || !canvas) return;
    const dpr = Math.min(window.devicePixelRatio || 1, 2);
    const ctx = canvas.getContext('2d');
    if (!ctx) return;

    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    ctx.clearRect(0, 0, size.width, size.height);

    // Warm almanac parchment background
    ctx.fillStyle = isDark ? '#201C18' : '#F3ECE0';
    ctx.fillRect(0, 0, size.width, size.height);

    // Subtle topo grid lines
    ctx.strokeStyle = isDark ? 'rgba(255,255,255,0.04)' : 'rgba(92,85,77,0.08)';
    ctx.lineWidth = 1;
    const gridStep = 48;
    ctx.beginPath();
    for (let x = gridStep; x < size.width; x += gridStep) {
      ctx.moveTo(x, 0);
      ctx.lineTo(x, size.height);
    }
    for (let y = gridStep; y < size.height; y += gridStep) {
      ctx.moveTo(0, y);
      ctx.lineTo(size.width, y);
    }
    ctx.stroke();

    // Batched 5-path OSM road renderer (matches Android CourseMapRoadRenderer.kt)
    if (showRoads && roads.length > 0) {
      const tiers: RoadTier[] = ['TERTIARY', 'SECONDARY', 'PRIMARY', 'TRUNK', 'MOTORWAY'];
      for (const tier of tiers) {
        const style = ROAD_STYLE[tier];
        ctx.beginPath();
        let count = 0;
        for (const road of roads) {
          if (road.tier !== tier || road.points.length < 2) continue;
          const [x0, y0] = project(road.points[0][0], road.points[0][1]);
          ctx.moveTo(x0, y0);
          for (let i = 1; i < road.points.length; i++) {
            const [xi, yi] = project(road.points[i][0], road.points[i][1]);
            ctx.lineTo(xi, yi);
          }
          count++;
        }
        if (count > 0) {
          ctx.strokeStyle = isDark ? style.colorDark : style.colorLight;
          ctx.lineWidth = style.width * Math.min(1.6, Math.sqrt(transform.zoom));
          ctx.lineCap = 'round';
          ctx.lineJoin = 'round';
          ctx.stroke();
        }
      }
    }

    // Full course route halo + ribbon
    if (routePoints.length >= 2) {
      ctx.beginPath();
      const [sx, sy] = project(routePoints[0].lat, routePoints[0].lng);
      ctx.moveTo(sx, sy);
      for (let i = 1; i < routePoints.length; i++) {
        const [px, py] = project(routePoints[i].lat, routePoints[i].lng);
        ctx.lineTo(px, py);
      }
      ctx.strokeStyle = isDark ? 'rgba(25,22,19,0.85)' : 'rgba(255,253,249,0.92)';
      ctx.lineWidth = 8;
      ctx.lineCap = 'round';
      ctx.lineJoin = 'round';
      ctx.stroke();

      ctx.strokeStyle = isDark ? 'rgba(234,124,99,0.45)' : 'rgba(200,75,49,0.34)';
      ctx.lineWidth = 4.5;
      ctx.stroke();

    }
  }, [visible, isDark, project, roads, routePoints, showRoads, size, transform.zoom]);

  useEffect(() => {
    const canvas = progressCanvasRef.current;
    if (!visible || !canvas) return;
    const dpr = Math.min(window.devicePixelRatio || 1, 2);
    const ctx = canvas.getContext('2d');
    if (!ctx) return;
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    ctx.clearRect(0, 0, size.width, size.height);
    ctx.lineCap = 'round';
    ctx.lineJoin = 'round';
    if (routePoints.length >= 2) {
      const [sx, sy] = project(routePoints[0].lat, routePoints[0].lng);
      // Completed portion up to runnerPosition.km
      if (runnerPosition && runnerPosition.km > 0.05) {
        ctx.beginPath();
        ctx.moveTo(sx, sy);
        for (let i = 1; i < routePoints.length; i++) {
          const pt = routePoints[i];
          if (pt.km <= runnerPosition.km) {
            const [px, py] = project(pt.lat, pt.lng);
            ctx.lineTo(px, py);
          } else {
            const [rx, ry] = project(runnerPosition.lat, runnerPosition.lng);
            ctx.lineTo(rx, ry);
            break;
          }
        }
        ctx.strokeStyle = isDark ? '#EA7C63' : '#C84B31';
        ctx.lineWidth = 5;
        ctx.stroke();
      }

      // Start & Finish badges
      const startPt = routePoints[0];
      const finishPt = routePoints[routePoints.length - 1];
      const [stX, stY] = project(startPt.lat, startPt.lng);
      const [fnX, fnY] = project(finishPt.lat, finishPt.lng);

      const drawAnchor = (x: number, y: number, label: string, fill: string) => {
        ctx.beginPath();
        ctx.arc(x, y, 8, 0, Math.PI * 2);
        ctx.fillStyle = fill;
        ctx.fill();
        ctx.lineWidth = 2;
        ctx.strokeStyle = isDark ? '#24201C' : '#FFFDF9';
        ctx.stroke();
        ctx.fillStyle = '#FFFFFF';
        ctx.font = '700 9px "Plus Jakarta Sans", sans-serif';
        ctx.textAlign = 'center';
        ctx.textBaseline = 'middle';
        ctx.fillText(label, x, y + 0.5);
      };
      drawAnchor(stX, stY, 'S', '#2D5A43');
      drawAnchor(fnX, fnY, 'F', '#1E1B18');
    }

    // Viewing spot, parking pin, & break stop medallions
    const parkingFill = isDark ? '#7EB4E2' : '#2B5B84';

    // Draw subtle dotted tether lines from off-course address/parking pins (>=60m) to their snapped course anchor
    if (routePoints.length >= 2) {
      const routeAccent = isDark ? '#EA7C63' : '#C84B31';
      for (const item of schedule) {
        if (item.isSkippedByMe || item.isBreakStop) continue;
        const snap = snapPointToRoute(item.spot.latitude, item.spot.longitude, routePoints);
        if (snap.offCourseMeters < 60) continue;
        const [px, py] = project(item.spot.latitude, item.spot.longitude);
        const [ax, ay] = project(snap.snappedLat, snap.snappedLng);
        const tetherColor = item.isParkingStop ? parkingFill : routeAccent;
        ctx.save();
        ctx.beginPath();
        ctx.setLineDash([4, 4]);
        ctx.moveTo(px, py);
        ctx.lineTo(ax, ay);
        ctx.strokeStyle = tetherColor;
        ctx.globalAlpha = 0.72;
        ctx.lineWidth = 2;
        ctx.lineCap = 'round';
        ctx.stroke();
        ctx.setLineDash([]);
        ctx.globalAlpha = 1;
        ctx.beginPath();
        ctx.arc(ax, ay, 4, 0, Math.PI * 2);
        ctx.fillStyle = tetherColor;
        ctx.fill();
        ctx.lineWidth = 1.5;
        ctx.strokeStyle = isDark ? '#24201C' : '#FFFDF9';
        ctx.stroke();
        ctx.restore();
      }
    }

    let cheerCounter = 0;
    schedule.forEach((item) => {
      if (!item.isBreakStop && !item.isParkingStop) {
        cheerCounter += 1;
      }
      const [x, y] = project(item.spot.latitude, item.spot.longitude);
      const isSelected = item.spot.id === selectedSpotId;
      const isSkipped = item.isSkippedByMe;
      const isBreak = item.isBreakStop;
      const isParking = item.isParkingStop;
      const color = isSkipped
        ? isDark
          ? '#6E655C'
          : '#9A8F82'
        : isBreak
          ? '#C98A2C'
          : isParking
            ? parkingFill
            : FEASIBILITY_COLORS[item.feasibility];
      const radius = isSelected ? 14 : 11;

      ctx.save();
      if (isSkipped) {
        ctx.globalAlpha = 0.55;
      }

      if (isSelected) {
        ctx.beginPath();
        ctx.arc(x, y, radius + 5, 0, Math.PI * 2);
        ctx.fillStyle = isBreak
          ? 'rgba(201,138,44,0.28)'
          : isParking
            ? 'rgba(43,91,132,0.28)'
            : isDark
              ? 'rgba(234,124,99,0.28)'
              : 'rgba(200,75,49,0.22)';
        ctx.fill();
      }

      ctx.beginPath();
      if (isBreak || isParking) {
        ctx.roundRect(x - radius, y - radius, radius * 2, radius * 2, 6);
      } else {
        ctx.arc(x, y, radius, 0, Math.PI * 2);
      }
      ctx.fillStyle = color;
      ctx.fill();
      ctx.lineWidth = isSelected ? 3 : 2;
      ctx.strokeStyle = isDark ? '#24201C' : '#FFFDF9';
      if (isSkipped) {
        ctx.setLineDash([3, 2]);
      }
      ctx.stroke();
      ctx.setLineDash([]);

      ctx.fillStyle = isParking && isDark ? '#0F2B44' : '#FFFFFF';
      ctx.font = `700 ${isSelected ? 11 : 10}px "JetBrains Mono", monospace`;
      ctx.textAlign = 'center';
      ctx.textBaseline = 'middle';
      const glyph = isBreak
        ? item.spot.breakCategory === 'COFFEE'
          ? 'C'
          : item.spot.breakCategory === 'FOOD'
            ? 'F'
            : item.spot.breakCategory === 'REGROUP'
              ? 'G'
              : 'R'
        : isParking
          ? 'P'
          : String(cheerCounter);
      ctx.fillText(glyph, x, y + 0.5);
      ctx.restore();

      // Compact label pill when selected or zoomed in
      if (isSelected || transform.zoom >= 1.55) {
        const suffix = isBreak
          ? `${item.spot.plannedStayMinutes || 25}m Break`
          : isParking
            ? (item.parkingWalkMinutes ?? 0) > 0
              ? `Parking · ${item.parkingWalkMinutes}m walk`
              : 'Parking'
            : formatDistance(item.spot.distanceKm, useMiles);
        const text = `${item.spot.name} · ${suffix}${isSkipped ? ' (Skipped)' : ''}`;
        ctx.font = '600 10px "Plus Jakarta Sans", sans-serif';
        const metrics = ctx.measureText(text);
        const pw = metrics.width + 12;
        const ph = 18;
        const px = x - pw / 2;
        const py = y - radius - ph - 5;
        ctx.fillStyle = isDark ? 'rgba(36,32,28,0.92)' : 'rgba(255,253,249,0.94)';
        ctx.strokeStyle = isBreak
          ? '#C98A2C'
          : isParking
            ? parkingFill
            : isDark
              ? '#4F463D'
              : '#D5CBB9';
        ctx.lineWidth = 1;
        ctx.beginPath();
        ctx.roundRect(px, py, pw, ph, 6);
        ctx.fill();
        ctx.stroke();
        ctx.fillStyle = isDark ? '#F3ECE2' : '#1E1B18';
        ctx.textAlign = 'center';
        ctx.textBaseline = 'middle';
        ctx.fillText(text, x, py + ph / 2);
      }
    });
  }, [
    visible,
    isDark,
    project,
    routePoints,
    runnerPosition,
    schedule,
    selectedSpotId,
    size.height,
    size.width,
    transform.zoom,
    useMiles,
  ]);

  // Isolated lightweight runner pulse animation overlay
  useEffect(() => {
    const canvas = pulseCanvasRef.current;
    if (!visible || !canvas) return;
    if (!runnerPosition || routePoints.length < 2) {
      canvas.getContext('2d')?.clearRect(0, 0, size.width, size.height);
      return;
    }
    const dpr = Math.min(window.devicePixelRatio || 1, 2);
    const ctx = canvas.getContext('2d');
    if (!ctx) return;

    let rafId = 0;
    const reduceMotion = window.matchMedia('(prefers-reduced-motion: reduce)').matches;

    const drawFrame = (now: number) => {
      const t = reduceMotion ? 1 : (now % 1600) / 1600;
      ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
      ctx.clearRect(0, 0, size.width, size.height);

      const [rx, ry] = project(runnerPosition.lat, runnerPosition.lng);

      // Expanding pulse ring
      ctx.beginPath();
      ctx.arc(rx, ry, 8 + t * 14, 0, Math.PI * 2);
      ctx.strokeStyle = isDark
        ? `rgba(234, 124, 99, ${(1 - t) * 0.7})`
        : `rgba(200, 75, 49, ${(1 - t) * 0.7})`;
      ctx.lineWidth = 2.5;
      ctx.stroke();

      // Solid runner beacon
      ctx.beginPath();
      ctx.arc(rx, ry, 7, 0, Math.PI * 2);
      ctx.fillStyle = isDark ? '#EA7C63' : '#C84B31';
      ctx.fill();
      ctx.lineWidth = 2.5;
      ctx.strokeStyle = '#FFFFFF';
      ctx.stroke();

      if (!reduceMotion) rafId = window.requestAnimationFrame(drawFrame);
    };

    rafId = window.requestAnimationFrame(drawFrame);
    return () => window.cancelAnimationFrame(rafId);
  }, [visible, isDark, project, routePoints.length, runnerPosition?.lat, runnerPosition?.lng, size.height, size.width]);

  // Pointer & touch interactions: pan, pinch-zoom, tap-spot, long-press route to pin
  const gestureRef = useRef<{
    pointers: Map<number, { x: number; y: number }>;
    startTransform: ViewportTransform;
    startCenter: { x: number; y: number };
    startDist: number;
    moved: boolean;
    longPressTimer: number | null;
    lastTapTime: number;
  }>({
    pointers: new Map(),
    startTransform: { zoom: 1, panX: 0, panY: 0 },
    startCenter: { x: 0, y: 0 },
    startDist: 0,
    moved: false,
    longPressTimer: null,
    lastTapTime: 0,
  });

  const cancelLongPress = () => {
    if (gestureRef.current.longPressTimer !== null) {
      window.clearTimeout(gestureRef.current.longPressTimer);
      gestureRef.current.longPressTimer = null;
    }
  };

  useEffect(() => {
    const gesture = gestureRef.current;
    return () => {
      if (gesture.longPressTimer !== null) window.clearTimeout(gesture.longPressTimer);
      gesture.pointers.clear();
    };
  }, [visible]);

  const findNearestRoutePoint = useCallback(
    (clientX: number, clientY: number): RoutePoint | null => {
      const rect = containerRef.current?.getBoundingClientRect();
      if (!rect || routePoints.length < 2) return null;
      const x = clientX - rect.left;
      const y = clientY - rect.top;
      let bestPoint: RoutePoint | null = null;
      let bestDist = Infinity;
      for (const pt of routePoints) {
        const [px, py] = project(pt.lat, pt.lng);
        const d = Math.hypot(px - x, py - y);
        if (d < bestDist) {
          bestDist = d;
          bestPoint = pt;
        }
      }
      return bestDist <= 38 ? bestPoint : null;
    },
    [project, routePoints],
  );

  const findHitSpot = useCallback(
    (clientX: number, clientY: number): string | null => {
      const rect = containerRef.current?.getBoundingClientRect();
      if (!rect) return null;
      const x = clientX - rect.left;
      const y = clientY - rect.top;
      for (let i = schedule.length - 1; i >= 0; i--) {
        const s = schedule[i];
        const [sx, sy] = project(s.spot.latitude, s.spot.longitude);
        if (Math.hypot(sx - x, sy - y) <= 22) {
          return s.spot.id;
        }
      }
      return null;
    },
    [project, schedule],
  );

  const handlePointerDown = (e: React.PointerEvent<HTMLDivElement>) => {
    if ((e.target as HTMLElement).closest('button')) return;
    e.currentTarget.setPointerCapture(e.pointerId);
    const g = gestureRef.current;
    g.pointers.set(e.pointerId, { x: e.clientX, y: e.clientY });
    g.moved = false;
    g.startTransform = transform;

    if (g.pointers.size === 1) {
      g.startCenter = { x: e.clientX, y: e.clientY };
      cancelLongPress();
      const downX = e.clientX;
      const downY = e.clientY;
      if (onLongPressRoute) g.longPressTimer = window.setTimeout(() => {
        if (!g.moved && g.pointers.size === 1) {
          const near = findNearestRoutePoint(downX, downY);
          if (near) {
            onLongPressRoute(near);
          }
        }
      }, 550);
    } else if (g.pointers.size === 2) {
      cancelLongPress();
      const [p1, p2] = Array.from(g.pointers.values());
      g.startCenter = { x: (p1.x + p2.x) / 2, y: (p1.y + p2.y) / 2 };
      g.startDist = Math.max(10, Math.hypot(p2.x - p1.x, p2.y - p1.y));
    }
  };

  const handlePointerMove = (e: React.PointerEvent<HTMLDivElement>) => {
    const g = gestureRef.current;
    if (!g.pointers.has(e.pointerId)) return;
    g.pointers.set(e.pointerId, { x: e.clientX, y: e.clientY });

    if (g.pointers.size === 1) {
      const dx = e.clientX - g.startCenter.x;
      const dy = e.clientY - g.startCenter.y;
      if (Math.hypot(dx, dy) > 8) {
        g.moved = true;
        cancelLongPress();
      }
      if (g.moved) {
        setTransform({
          zoom: g.startTransform.zoom,
          panX: g.startTransform.panX + dx,
          panY: g.startTransform.panY + dy,
        });
      }
    } else if (g.pointers.size === 2) {
      g.moved = true;
      const [p1, p2] = Array.from(g.pointers.values());
      const center = { x: (p1.x + p2.x) / 2, y: (p1.y + p2.y) / 2 };
      const dist = Math.max(10, Math.hypot(p2.x - p1.x, p2.y - p1.y));
      const nextZoom = Math.min(5, Math.max(1, g.startTransform.zoom * (dist / g.startDist)));
      setTransform({
        zoom: nextZoom,
        panX: g.startTransform.panX + (center.x - g.startCenter.x),
        panY: g.startTransform.panY + (center.y - g.startCenter.y),
      });
    }
  };

  const handlePointerUp = (e: React.PointerEvent<HTMLDivElement>) => {
    const g = gestureRef.current;
    cancelLongPress();
    const wasSingleTap = !g.moved && g.pointers.size === 1;
    g.pointers.delete(e.pointerId);

    if (wasSingleTap) {
      const now = Date.now();
      const hitSpotId = findHitSpot(e.clientX, e.clientY);
      if (hitSpotId) {
        onSelectSpot(hitSpotId);
      } else if (now - g.lastTapTime < 280) {
        setTransform({ zoom: 1, panX: 0, panY: 0 });
      }
      g.lastTapTime = now;
    }
  };

  const handleWheel = (e: React.WheelEvent<HTMLDivElement>) => {
    e.preventDefault();
    const factor = e.deltaY < 0 ? 1.18 : 1 / 1.18;
    setTransform((prev) => ({
      ...prev,
      zoom: Math.min(5, Math.max(1, prev.zoom * factor)),
    }));
  };

  const zoomBy = (factor: number) => {
    setTransform((prev) => ({
      ...prev,
      zoom: Math.min(5, Math.max(1, prev.zoom * factor)),
    }));
  };

  return (
    <div
      ref={containerRef}
      onPointerDown={handlePointerDown}
      onPointerMove={handlePointerMove}
      onPointerUp={handlePointerUp}
      onPointerCancel={handlePointerUp}
      onWheel={handleWheel}
      className={`relative overflow-hidden rounded-2xl border border-[var(--border)] select-none touch-none ${className}`}
      style={{ minHeight: 300 }}
      aria-label="Interactive marathon course map"
    >
      <canvas ref={baseCanvasRef} className="absolute inset-0 h-full w-full" />
      <canvas ref={progressCanvasRef} className="pointer-events-none absolute inset-0 h-full w-full" />
      <canvas ref={pulseCanvasRef} className="pointer-events-none absolute inset-0 h-full w-full" />

      {/* Top-right Controls */}
      <div className="absolute top-3 right-3 z-10 flex flex-col gap-1.5">
        <button
          type="button"
          onClick={() => setShowRoads((v) => !v)}
          aria-pressed={showRoads}
          title="Toggle major roads overlay"
          className={`flex h-9 items-center gap-1.5 rounded-xl border px-2.5 text-xs font-semibold shadow-sm transition ${
            showRoads
              ? 'border-[var(--primary)] bg-[var(--surface)] text-[var(--primary)]'
              : 'border-[var(--border)] bg-[var(--surface)]/90 text-[var(--muted)]'
          }`}
        >
          <Route className="h-3.5 w-3.5" />
          Roads
        </button>
        <div className="flex flex-col overflow-hidden rounded-xl border border-[var(--border)] bg-[var(--surface)]/95 shadow-sm">
          <button
            type="button"
            onClick={() => zoomBy(1.35)}
            aria-label="Zoom in"
            className="flex h-11 w-11 items-center justify-center text-[var(--foreground)] hover:bg-[var(--surface-variant)]"
          >
            <Plus className="h-4 w-4" />
          </button>
          <button
            type="button"
            onClick={() => zoomBy(1 / 1.35)}
            aria-label="Zoom out"
            className="flex h-11 w-11 items-center justify-center border-t border-[var(--border)] text-[var(--foreground)] hover:bg-[var(--surface-variant)]"
          >
            <Minus className="h-4 w-4" />
          </button>
          {transform.zoom > 1.02 || Math.abs(transform.panX) > 4 || Math.abs(transform.panY) > 4 ? (
            <button
              type="button"
              onClick={() => setTransform({ zoom: 1, panX: 0, panY: 0 })}
              aria-label="Reset map view"
              className="flex h-11 w-11 items-center justify-center border-t border-[var(--border)] text-[var(--primary)] hover:bg-[var(--surface-variant)]"
            >
              <RotateCcw className="h-3.5 w-3.5" />
            </button>
          ) : null}
        </div>
      </div>

      {/* Bottom-left instruction pill — kept separate from OSM attribution */}
      <div className="pointer-events-none absolute bottom-3 left-3 z-10 flex max-w-[66%] items-center gap-2 rounded-full border border-[var(--border)] bg-[var(--surface)]/90 px-3 py-1 text-[11px] font-medium text-[var(--muted)] shadow-sm backdrop-blur-xs">
        <span className="truncate">{onLongPressRoute ? 'Hold route to pin · Tap markers' : 'Tap markers'}</span>
        {schedule.some((s) => s.isParkingStop) ? (
          <span className="inline-flex shrink-0 items-center gap-1 font-semibold text-[var(--parking)]">
            <span className="inline-flex h-4 w-4 items-center justify-center rounded-[4px] bg-[var(--parking)] font-mono-num text-[9px] font-bold text-white">
              P
            </span>
            Parking
          </span>
        ) : null}
      </div>

      {/* Dedicated bottom-right OpenStreetMap attribution pill (never clipped) */}
      {showRoads && roads.length > 0 ? (
        <a
          href="https://www.openstreetmap.org/copyright"
          target="_blank"
          rel="noopener noreferrer"
          className="absolute right-3 bottom-3 z-10 rounded-full border border-[var(--border)] bg-[var(--surface)]/92 px-2.5 py-1 text-[10px] font-medium text-[var(--muted)] shadow-sm hover:text-[var(--foreground)]"
        >
          © OpenStreetMap
        </a>
      ) : null}
    </div>
  );
};
