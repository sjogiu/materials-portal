import type { Table } from "./workflow";
export const missing = (v: string) => /^(null|na|nan|n\/a)?$/i.test(v.trim());
export function profile(table: Table) {
  return table.headers.map((name, i) => {
    const raw = table.rows.map((r) => r[i]).filter((v) => !missing(v));
    const values = raw
      .map(Number)
      .filter(Number.isFinite)
      .sort((a, b) => a - b);
    const numeric = values.length > 0 && raw.length === values.length;
    const q = (f: number) => values[Math.floor((values.length - 1) * f)];
    const gap = (q(0.75) - q(0.25)) * 1.5;
    return {
      name,
      numeric,
      min: q(0),
      max: q(1),
      empty: table.rows.length - raw.length,
      low: q(0.25) - gap,
      high: q(0.75) + gap,
      unusual: numeric
        ? values.filter((v) => v < q(0.25) - gap || v > q(0.75) + gap).length
        : 0,
    };
  });
}
export function clean(
  table: Table,
  target: string,
  dropMissing: boolean,
  unique: boolean,
  excluded: ReadonlySet<number> = new Set(),
) {
  const i = table.headers.indexOf(target);
  const included = table.rows.filter((_, j) => !excluded.has(j));
  const kept = included.filter(
    (row) => !dropMissing || i < 0 || !missing(row[i]),
  );
  const known = new Set<string>();
  const rows = kept.filter((row) => {
    const key = JSON.stringify(row);
    if (unique && known.has(key)) return false;
    known.add(key);
    return true;
  });
  return {
    table: { headers: table.headers, rows },
    removedTargets: included.length - kept.length,
    removedDuplicates: kept.length - rows.length,
  };
}
export function correlations(table: Table, features: string[], target: string) {
  const y = table.headers.indexOf(target);
  return features.map((name) => {
    const x = table.headers.indexOf(name);
    const pairs = table.rows
      .filter((r) => !missing(r[x]) && !missing(r[y]))
      .map((r) => [+r[x], +r[y]]);
    const avg = (i: number) =>
      pairs.reduce((sum, row) => sum + row[i], 0) / pairs.length;
    const a = avg(0),
      b = avg(1);
    let xy = 0,
      xx = 0,
      yy = 0;
    for (const [u, v] of pairs) {
      xy += (u - a) * (v - b);
      xx += (u - a) ** 2;
      yy += (v - b) ** 2;
    }
    return { name, value: xx && yy ? xy / Math.sqrt(xx * yy) : null };
  });
}
export function related(table: Table, features: string[]) {
  const pairs: string[] = [];
  if (features.length > 30) return pairs;
  features.forEach((name, i) => {
    for (const p of correlations(table, features.slice(i + 1), name))
      if (p.value != null && Math.abs(p.value) >= 0.95)
        pairs.push(
          name + " 与 " + p.name + "（r = " + p.value.toFixed(3) + "）",
        );
  });
  return pairs;
}
