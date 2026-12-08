// Run with: npm install && npm test
import { test, before, after, beforeEach } from 'node:test';
import { readFileSync } from 'node:fs';
import { initializeTestEnvironment, assertSucceeds, assertFails } from '@firebase/rules-unit-testing';
import {
  doc, getDoc, getDocs, setDoc, updateDoc, deleteDoc, collection, query, where,
  writeBatch, arrayUnion, arrayRemove, deleteField, serverTimestamp,
} from 'firebase/firestore';

let env;
const HID = 'house1';
const CODE = 'ABC234';

before(async () => {
  env = await initializeTestEnvironment({
    projectId: 'demo-hearth',
    firestore: { rules: readFileSync('../firestore.rules', 'utf8') },
  });
});
after(() => env.cleanup());
beforeEach(() => env.clearFirestore());

const db = (uid) => env.authenticatedContext(uid).firestore();

async function signUp(uid, name) {
  await assertSucceeds(setDoc(doc(db(uid), 'users', uid), { displayName: name, email: `${uid}@x`, householdId: null }));
}

// Mirrors HouseholdRepository.create
async function createHousehold(uid, name = 'Home') {
  const d = db(uid);
  const b = writeBatch(d);
  b.set(doc(d, 'households', HID), {
    name, inviteCode: CODE, memberIds: [uid], members: { [uid]: 'Alice' }, createdBy: uid, createdAt: serverTimestamp(),
  });
  b.set(doc(d, 'invites', CODE), { householdId: HID });
  b.update(doc(d, 'users', uid), { householdId: HID });
  return b.commit();
}

// Mirrors HouseholdRepository.join
async function join(uid, code) {
  const d = db(uid);
  const invite = await getDoc(doc(d, 'invites', code));
  const hid = invite.data().householdId;
  await updateDoc(doc(d, 'households', hid), { memberIds: arrayUnion(uid), [`members.${uid}`]: 'Bob', joinCode: code });
  await updateDoc(doc(d, 'users', uid), { householdId: hid });
}

test('create a household in one batch', async () => {
  await signUp('alice', 'Alice');
  await assertSucceeds(createHousehold('alice'));
});

test('cannot point your profile at a household you are not in', async () => {
  await signUp('alice', 'Alice');
  await createHousehold('alice');
  await signUp('mallory', 'M');
  await assertFails(updateDoc(doc(db('mallory'), 'users', 'mallory'), { householdId: HID }));
});

test('join with the invite code, then see household data', async () => {
  await signUp('alice', 'Alice');
  await createHousehold('alice');
  await assertSucceeds(setDoc(doc(db('alice'), 'households', HID, 'recipes', 'r1'), { title: 'Soup' }));
  await signUp('bob', 'Bob');
  await assertFails(getDoc(doc(db('bob'), 'households', HID, 'recipes', 'r1')));
  await assertSucceeds(join('bob', CODE));
  await assertSucceeds(getDoc(doc(db('bob'), 'households', HID, 'recipes', 'r1')));
});

test('cannot join with a wrong code or add someone else', async () => {
  await signUp('alice', 'Alice');
  await createHousehold('alice');
  await signUp('mallory', 'M');
  await assertFails(updateDoc(doc(db('mallory'), 'households', HID), {
    memberIds: arrayUnion('mallory'), 'members.mallory': 'M', joinCode: 'WRONG1',
  }));
  await assertFails(updateDoc(doc(db('mallory'), 'households', HID), {
    memberIds: arrayUnion('mallory', 'eve'), 'members.mallory': 'M', joinCode: CODE,
  }));
  await assertFails(updateDoc(doc(db('mallory'), 'households', HID), {
    memberIds: arrayUnion('mallory'), 'members.mallory': 'M', joinCode: CODE, name: 'Pwned',
  }));
});

test('invite codes cannot be listed', async () => {
  await signUp('alice', 'Alice');
  await createHousehold('alice');
  await assertFails(getDocs(collection(db('bob'), 'invites')));
});

test('members can leave but cannot remove others', async () => {
  await signUp('alice', 'Alice');
  await createHousehold('alice');
  await signUp('bob', 'Bob');
  await join('bob', CODE);
  await assertFails(updateDoc(doc(db('bob'), 'households', HID), { memberIds: arrayRemove('alice'), 'members.alice': deleteField() }));
  await assertSucceeds(updateDoc(doc(db('bob'), 'households', HID), { memberIds: arrayRemove('bob'), 'members.bob': deleteField() }));
  await assertSucceeds(updateDoc(doc(db('bob'), 'users', 'bob'), { householdId: null }));
  await assertFails(getDoc(doc(db('bob'), 'households', HID)));
});

test('regenerating the invite code', async () => {
  await signUp('alice', 'Alice');
  await createHousehold('alice');
  const d = db('alice');
  const b = writeBatch(d);
  b.set(doc(d, 'invites', 'NEW234'), { householdId: HID });
  b.update(doc(d, 'households', HID), { inviteCode: 'NEW234' });
  b.delete(doc(d, 'invites', CODE));
  await assertSucceeds(b.commit());
});

test('private lists are only visible to their owner; shared lists to all members', async () => {
  await signUp('alice', 'Alice');
  await createHousehold('alice');
  await signUp('bob', 'Bob');
  await join('bob', CODE);
  const a = db('alice');
  await assertSucceeds(setDoc(doc(a, 'households', HID, 'lists', 'private'), { name: 'Gifts', ownerId: 'alice', shared: false }));
  await assertSucceeds(setDoc(doc(a, 'households', HID, 'lists', 'shared'), { name: 'Weekly', ownerId: 'alice', shared: true }));
  await assertSucceeds(setDoc(doc(a, 'households', HID, 'lists', 'private', 'items', 'i1'), { name: 'Book', checked: false }));

  const b = db('bob');
  const lists = collection(b, 'households', HID, 'lists');
  // The two queries the app runs (SharedQueries.visibleTo).
  const shared = await assertSucceeds(getDocs(query(lists, where('shared', '==', true))));
  const own = await assertSucceeds(getDocs(query(lists, where('ownerId', '==', 'bob'))));
  if (shared.size !== 1 || own.size !== 0) throw new Error(`unexpected sizes ${shared.size} ${own.size}`);
  await assertFails(getDocs(lists)); // an unfiltered query could reveal private lists
  await assertFails(getDoc(doc(b, 'households', HID, 'lists', 'private', 'items', 'i1')));
  await assertSucceeds(setDoc(doc(b, 'households', HID, 'lists', 'shared', 'items', 'i2'), { name: 'Milk', checked: false }));
  // Bob can't make Alice's shared list private, or claim it.
  await assertFails(updateDoc(doc(b, 'households', HID, 'lists', 'shared'), { shared: false }));
  await assertFails(updateDoc(doc(b, 'households', HID, 'lists', 'shared'), { ownerId: 'bob' }));
  await assertSucceeds(updateDoc(doc(b, 'households', HID, 'lists', 'shared'), { name: 'Weekly shop' }));
  // Nor create a list in Alice's name.
  await assertFails(setDoc(doc(b, 'households', HID, 'lists', 'fake'), { name: 'x', ownerId: 'alice', shared: true }));
});

test('outsiders cannot touch anything in the household', async () => {
  await signUp('alice', 'Alice');
  await createHousehold('alice');
  const m = db('mallory');
  await assertFails(getDoc(doc(m, 'households', HID)));
  await assertFails(setDoc(doc(m, 'households', HID, 'pantry', 'milk'), { name: 'milk', outOfStock: true }));
  await assertFails(getDocs(query(collection(m, 'households', HID, 'notes'), where('shared', '==', true))));
  await assertFails(getDoc(doc(env.unauthenticatedContext().firestore(), 'invites', CODE)));
});
