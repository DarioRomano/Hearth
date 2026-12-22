import { expect, it } from 'vitest';
import { byRoom, moveDevice, moveRoom } from './rooms';

const d = (id: string, room?: string) => ({ id, room });
const home = [d('a'), d('b', 'Kitchen'), d('c', 'Hall'), d('e', 'Kitchen')];

it('groups by room, with the rest last', () => {
  expect(byRoom(home).map((r) => r.room + ':' + r.devices.map((x) => x.id))).toEqual(['Kitchen:b,e', 'Hall:c', ':a']);
});
it('moves a device within its room only', () => {
  expect(moveDevice(home, 'e', -1)).toEqual(['e', 'b', 'c', 'a']);
  expect(moveDevice(home, 'b', -1)).toEqual(['b', 'e', 'c', 'a']);
});
it('moves a room, but not past the ones without a room', () => {
  expect(moveRoom(home, 'Hall', -1)).toEqual(['c', 'b', 'e', 'a']);
  expect(moveRoom(home, 'Hall', 1)).toEqual(['b', 'e', 'c', 'a']);
  expect(moveRoom(home, 'Kitchen', -1)).toEqual(['b', 'e', 'c', 'a']);
});
