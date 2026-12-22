type Placed = { id: string; room?: string };

/** Devices under their rooms, rooms in the order of their first device; those without a room last. */
export function byRoom<T extends Placed>(devices: T[]): { room: string; devices: T[] }[] {
  const rooms = new Map<string, T[]>();
  for (const d of devices) rooms.set(d.room ?? '', [...(rooms.get(d.room ?? '') ?? []), d]);
  return [...rooms].map(([room, devices]) => ({ room, devices })).sort((a, b) => Number(!a.room) - Number(!b.room));
}

const swap = <T>(list: T[], i: number, j: number) => {
  const out = [...list];
  if (i >= 0 && j >= 0 && i < out.length && j < out.length) [out[i], out[j]] = [out[j], out[i]];
  return out;
};
const ids = (rooms: { devices: Placed[] }[]) => rooms.flatMap((r) => r.devices.map((d) => d.id));

/** All ids in order, after moving one device a place earlier (-1) or later (1) in its room. */
export function moveDevice(devices: Placed[], id: string, by: number): string[] {
  return ids(byRoom(devices).map((r) => {
    const i = r.devices.findIndex((d) => d.id === id);
    return i < 0 ? r : { ...r, devices: swap(r.devices, i, i + by) };
  }));
}

/** All ids in order, after moving a whole room up (-1) or down (1). */
export function moveRoom(devices: Placed[], room: string, by: number): string[] {
  const rooms = byRoom(devices);
  const i = rooms.findIndex((r) => r.room === room);
  return ids(rooms[i + by]?.room ? swap(rooms, i, i + by) : rooms); // "Other" stays last
}
