package app.hearth.data

import app.hearth.data.model.Ingredient
import app.hearth.data.model.Recipe
import app.hearth.data.remote.ApiException
import app.hearth.data.remote.InMemorySessionStore
import app.hearth.data.remote.PocketBase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Runs the repositories against a real Hearth server. Skipped unless
 * HEARTH_TEST_URL points at one, e.g. `go run . serve` in server/:
 *
 *     HEARTH_TEST_URL=http://127.0.0.1:8090 ./gradlew testDebugUnitTest
 */
class ServerIntegrationTest {
    private val url = System.getenv("HEARTH_TEST_URL").orEmpty()

    private class Person(url: String) {
        val pb = PocketBase(InMemorySessionStore())
        val auth = AuthRepository(pb)
        val households = HouseholdRepository(pb)
        val shopping = ShoppingRepository(pb)
        val notes = NotesRepository(pb)
        val recipes = RecipeRepository(pb)
        val pantry = PantryRepository(pb)
        val friends = FriendsRepository(pb)
        val server = url
        val uid get() = auth.user.value!!.id
        val hid get() = auth.user.value!!.household!!
    }

    @Test
    fun householdRoundTrip() = runBlocking {
        assumeTrue("HEARTH_TEST_URL not set", url.isNotBlank())
        val tag = System.nanoTime().toString(36)
        val alice = Person(url)
        val bob = Person(url)
        alice.auth.register(url, "Alice", "alice-$tag@example.com", "password123")
        bob.auth.register(url, "Bob", "bob-$tag@example.com", "password123")
        assertNull(alice.auth.user.value!!.household)

        alice.households.create("The Testers")
        val household = alice.households.household(alice.hid).first()!!
        bob.households.join(household.inviteCode.lowercase())
        assertEquals(alice.hid, bob.hid)
        assertEquals(setOf("Alice", "Bob"), alice.households.household(alice.hid).first()!!.members.values.toSet())

        // Lists: Bob sees Alice's change live.
        val listId = alice.shopping.createList(alice.hid, alice.uid, "Weekly", shared = true)
        val bobsItems = bob.shopping.items(bob.hid, listId)
        assertEquals(0, bobsItems.first().size)
        val private = alice.shopping.createList(alice.hid, alice.uid, "Secret", shared = false)
        assertTrue(bob.shopping.lists(bob.hid, bob.uid).first().none { it.id == private })

        alice.shopping.addItem(alice.hid, listId, alice.uid, "onions", "1")
        withTimeout(10_000) { bobsItems.first { it.size == 1 } }
        alice.shopping.addIngredients(alice.hid, listId, alice.uid, listOf(Ingredient("2", "Onion"), Ingredient("1 tin", "tomatoes")), "Soup")
        val items = withTimeout(10_000) { bobsItems.first { it.size == 2 } }
        assertEquals("1 + 2", items.first { it.name == "onions" }.quantity)
        assertEquals("Soup", items.first { it.name == "tomatoes" }.recipeTitle)

        // Bob may rename the shared list but not make it private.
        bob.shopping.updateList(bob.hid, listId, "Weekly shop", shared = null)
        try {
            bob.shopping.updateList(bob.hid, listId, "Weekly shop", shared = false)
            throw AssertionError("Bob changed sharing on Alice's list")
        } catch (_: ApiException) { }

        bob.shopping.setChecked(bob.hid, listId, items.first().id, true)
        bob.shopping.clearChecked(bob.hid, listId)
        assertEquals(1, alice.shopping.items(alice.hid, listId).first().size)

        // Spending: Bob sees what Alice's receipt came to live, and can put it right.
        val month = java.time.YearMonth.now().toString()
        val bobsMonth = SpendingRepository(bob.pb).month(month)
        assertEquals("", bobsMonth.first().first)
        val extras = ShoppingExtras(alice.pb, android.content.ContextWrapper(null))
        val read = Receipt(shop = "Corner shop", total = 12.5, date = "$month-01", currency = "EUR", lines = listOf(ReceiptLine("MILK", "milk", 1.5)))
        val kept = extras.keepReceipt(read)
        assertTrue(kept.id.isNotEmpty() && !kept.already)
        assertTrue(extras.keepReceipt(read).already)
        assertEquals(12.5, withTimeout(10_000) { bobsMonth.first { it.receipts.isNotEmpty() } }.total, 0.001)
        SpendingRepository(bob.pb).correct(kept.id, "Kiosk", "$month-02", 2.5)
        val put = withTimeout(10_000) { bobsMonth.first { it.total == 2.5 } }.receipts.single()
        assertEquals(listOf("Kiosk", "$month-02", "milk"), listOf(put.shop, put.date, put.lines!!.single().name))
        SpendingRepository(bob.pb).delete(kept.id)
        assertTrue(bobsMonth.first().receipts.isEmpty())

        // Ran out.
        bob.pantry.flagRanOut(bob.hid, bob.uid, "Eggs")
        alice.pantry.addStaple(alice.hid, "Rice")
        var pantry = alice.pantry.pantry(alice.hid).first()
        assertEquals(listOf("Eggs" to true, "Rice" to false), pantry.map { it.name to it.outOfStock })
        assertEquals(bob.uid, pantry.first().flaggedBy)
        assertNotNull(pantry.first().flaggedAt)
        alice.pantry.markBoughtByName(alice.hid, "egg")
        pantry = alice.pantry.pantry(alice.hid).first()
        assertFalse(pantry.first().outOfStock)
        alice.pantry.flagRanOut(alice.hid, alice.uid, "eggs")
        alice.pantry.markRestocked(alice.hid, pantry.first().id)
        assertFalse(alice.pantry.pantry(alice.hid).first().first().outOfStock)

        // Notes: private ones stay private; only the owner can change sharing.
        val noteId = alice.notes.save(alice.hid, alice.uid, null, "Plan", "Mon: soup", shared = false, pinned = true)
        assertTrue(bob.notes.notes(bob.hid, bob.uid).first().isEmpty())
        alice.notes.save(alice.hid, alice.uid, noteId, "Plan", "Mon: soup", shared = true, pinned = true)
        assertEquals("Plan", bob.notes.notes(bob.hid, bob.uid).first().single().title)
        bob.notes.save(bob.hid, bob.uid, noteId, "Plan", "Mon: soup\nTue: dal", shared = false, pinned = true)
        val note = alice.notes.note(alice.hid, noteId).first()!!
        assertTrue(note.shared)
        assertEquals("Mon: soup\nTue: dal", note.body)

        // Recipes, with a photo.
        val jpeg = javaClass.getResourceAsStream("/tiny.jpg")!!.readBytes()
        val recipeId = alice.recipes.save(
            alice.hid, alice.uid,
            Recipe(title = "Soup", ingredients = listOf(Ingredient("2", "onions")), steps = listOf("Cook."), tags = listOf("Quick ", "quick", "Vegan")),
            jpeg,
        )
        val recipe = bob.recipes.recipe(bob.hid, recipeId).first()!!
        assertEquals(listOf("quick", "vegan"), recipe.tags)
        assertEquals(jpeg.size, bob.pb.download(recipe.photoUrl!!).size)
        bob.recipes.save(bob.hid, bob.uid, recipe.copy(title = "Onion soup"))
        assertEquals("Onion soup", alice.recipes.recipes(alice.hid).first().single().title)
        assertNotNull(alice.recipes.recipe(alice.hid, recipeId).first()!!.photoUrl) // kept when not replaced

        // Deleting a list removes it for everyone; leaving loses access.
        alice.shopping.deleteList(alice.hid, listId)
        assertNull(bob.shopping.list(bob.hid, listId).first())
        val hid = bob.hid
        bob.households.leave()
        assertNull(bob.auth.user.value!!.household)
        assertTrue(bob.recipes.recipes(hid).first().isEmpty())

        alice.auth.signOut()
        assertNull(alice.auth.user.value)
    }

    /** Two households connect with a code, and one sends the other a recipe, which arrives live. */
    @Test
    fun swapRecipesRoundTrip() = runBlocking {
        assumeTrue("HEARTH_TEST_URL not set", url.isNotBlank())
        val tag = System.nanoTime().toString(36)
        val alice = Person(url)
        val luca = Person(url)
        alice.auth.register(url, "Alice", "alice-s$tag@example.com", "password123")
        luca.auth.register(url, "Luca", "luca-s$tag@example.com", "password123")
        alice.households.create("Home")
        luca.households.create("Away")
        assertTrue(alice.friends.friends().first().isEmpty())

        assertEquals("Home", luca.friends.connect(alice.friends.makeCode().lowercase()).name)
        val away = alice.friends.friends().first().single()
        assertEquals("Away" to listOf("Luca"), away.name to away.people)

        val jpeg = javaClass.getResourceAsStream("/tiny.jpg")!!.readBytes()
        val recipeId = alice.recipes.save(
            alice.hid, alice.uid, Recipe(title = "Lasagne", ingredients = listOf(Ingredient("500 g", "mince")), steps = listOf("Bake.")), jpeg,
        )
        val waiting = luca.friends.waiting(luca.hid)
        assertTrue(waiting.first().isEmpty())
        alice.friends.send(recipeId, away.id)
        val sent = withTimeout(10_000) { waiting.first { it.size == 1 } }.single()
        assertEquals("Lasagne" to "Alice (Home)", sent.recipe.title to sent.from)

        val kept = luca.recipes.recipe(luca.hid, luca.friends.keep(sent.id)).first()!!
        assertEquals(listOf(Ingredient("500 g", "mince")), kept.ingredients)
        assertEquals("Alice", kept.source)
        assertEquals(jpeg.size, luca.pb.download(kept.photoUrl!!).size)
        assertTrue(luca.friends.waiting(luca.hid).first().isEmpty())

        luca.friends.disconnect(luca.friends.friends().first().single().id)
        assertTrue(alice.friends.friends().first().isEmpty())
    }

    @Test
    fun unreachableServerIsReportedPlainly() = runBlocking {
        val pb = PocketBase(InMemorySessionStore())
        pb.setServer("127.0.0.1:1")
        val e = try { pb.signIn("a@example.com", "password123"); null } catch (e: ApiException) { e }
        assertEquals(0, e!!.status)
        assertTrue(e.message!!.startsWith("Can't reach the Hearth server"))
        assertFalse(pb.online.value)
    }

    /** Two people plan a dinner together: suggest, vote, pick, and the week's shopping onto a list. */
    @Test
    fun mealPlanRoundTrip() = runBlocking {
        assumeTrue("HEARTH_TEST_URL not set", url.isNotBlank())
        val tag = System.nanoTime().toString(36)
        val alice = Person(url)
        val bob = Person(url)
        alice.auth.register(url, "Alice", "alice-p$tag@example.com", "password123")
        bob.auth.register(url, "Bob", "bob-p$tag@example.com", "password123")
        alice.households.create("Planners")
        bob.households.join(alice.households.household(alice.hid).first()!!.inviteCode)
        val plans = PlanRepository(alice.pb)
        val bobPlans = PlanRepository(bob.pb)

        val salmon = alice.recipes.save(alice.hid, alice.uid, Recipe(
            title = "Salmon traybake", servings = "Serves 4", tags = listOf("dinner", "fish"),
            ingredients = listOf(Ingredient("4", "salmon fillets"), Ingredient("1 head", "broccoli"), Ingredient("250 g", "cherry tomatoes")),
        ))
        val monday = PlanRepository.mondayOf(java.time.LocalDate.now()).plusWeeks(1)
        val day = monday.plusDays(2).toString()
        val meal = plans.suggest(alice.hid, alice.uid, day, "Salmon traybake", salmon)
        var plan = bobPlans.plan(monday).first()!!
        val m = plan.days.first { it.date == day }.meals.single()
        assertEquals("everyday", m.health?.level)
        bobPlans.toggleVote(bob.hid, bob.uid, m)
        plan = plans.plan(monday).first()!!
        assertEquals(listOf(bob.uid), plan.days.first { it.date == day }.meals.single().votes)
        assertEquals(meal, plan.days.first { it.date == day }.chosen) // the only idea leads
        bobPlans.pick(meal)
        plan = plans.plan(monday).first()!!
        assertTrue(plan.days.first { it.date == day }.meals.single().picked)
        assertEquals(1, plan.summary.everyday)

        val listId = alice.shopping.createList(alice.hid, alice.uid, "Week", shared = true)
        // The week's shopping, for the two of them, without what's at home.
        alice.pantry.addStaple(alice.hid, "Cherry tomatoes")
        var week = plans.weekShop(monday.toString(), listId, emptyMap()).first().getOrThrow()
        assertEquals(listOf(4 to 2), week.meals.map { it.serves to it.people })
        assertEquals(
            listOf("salmon fillets 2 buy", "broccoli 1 head buy", "cherry tomatoes 125 g home"),
            week.items.map { "${it.name} ${it.quantity} ${it.state}" },
        )
        assertEquals("6", plans.weekShop(monday.toString(), null, mapOf(meal to 6)).first().getOrThrow().items.first().quantity)
        plans.shop(monday.toString(), listId, week.items.filter { it.ticked(mapOf("broccoli" to false)) })
        assertEquals(listOf("salmon fillets" to "2"), alice.shopping.items(alice.hid, listId).first().map { it.name to it.quantity })
        week = plans.weekShop(monday.toString(), listId, emptyMap()).first().getOrThrow()
        assertEquals(listOf("listed", "buy", "home"), week.items.map { it.state })

        // The household's own rating wins.
        plans.setHealth(salmon, "treat")
        assertEquals("treat", plans.health().first()[salmon]?.level)
    }

    /** Cooking a dish is remembered, with a thumb and a note, and the other person sees it. */
    @Test
    fun recipeMemoryRoundTrip() = runBlocking {
        assumeTrue("HEARTH_TEST_URL not set", url.isNotBlank())
        val tag = System.nanoTime().toString(36)
        val alice = Person(url)
        val bob = Person(url)
        alice.auth.register(url, "Alice", "alice-m$tag@example.com", "password123")
        bob.auth.register(url, "Bob", "bob-m$tag@example.com", "password123")
        alice.households.create("Cooks")
        bob.households.join(alice.households.household(alice.hid).first()!!.inviteCode)
        val hers = MemoryRepository(alice.pb)
        val his = MemoryRepository(bob.pb)
        val soup = alice.recipes.save(alice.hid, alice.uid, Recipe(title = "Soup", ingredients = listOf(Ingredient("2", "onions"))))

        assertTrue(his.all().first().isEmpty())
        assertEquals(15, hers.cooked(soup))
        assertNull(hers.cooked(soup, verdict = "up", note = "less salt"))
        withTimeout(10_000) { his.all().first { it[soup]?.favourite == true } }
        assertEquals(1, his.all().first()[soup]!!.times)
        val entry = his.cookings(soup).first().single()
        assertEquals("less salt" to alice.uid, entry.note to entry.user)
        his.rate(soup, "down")
        assertEquals("down", hers.all().first()[soup]!!.verdictOf(bob.uid))
        assertFalse(hers.all().first()[soup]!!.favourite)
        hers.setNote(entry.id, "no salt")
        assertEquals("no salt", his.cookings(soup).first().single().note)
        his.forget(entry.id)
        assertTrue(hers.cookings(soup).first().isEmpty())
    }
}
