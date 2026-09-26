import type { WeightRecord } from "@life-assistant/contracts";
import { sortWeights } from "../../domain/weights.js";

export function WeightTrend({ rows }: { rows: WeightRecord[] }) {
  const values = sortWeights(rows.filter((row) => row.deletedAt === null)).slice(0, 10).reverse();
  if (values.length < 2) return <p className="weight-trend-empty">再记录一次，就能看到体重变化趋势。</p>;
  const weights = values.map((row) => row.weightGrams);
  const min = Math.min(...weights);
  const max = Math.max(...weights);
  const spread = Math.max(max - min, 1_000);
  const points = values.map((row, index) => {
    const x = values.length === 1 ? 150 : 10 + index * (280 / (values.length - 1));
    const y = 70 - ((row.weightGrams - min) / spread) * 55;
    return { x, y, id: row.id };
  });
  const path = points.map((point) => `${point.x},${point.y}`).join(" ");
  return <svg className="weight-trend" viewBox="0 0 300 82" role="img" aria-label={`最近 ${values.length} 次体重变化趋势`}>
    <line x1="10" y1="70" x2="290" y2="70" />
    <polyline points={path} />
    {points.map((point) => <circle key={point.id} cx={point.x} cy={point.y} r="3.5" />)}
  </svg>;
}
