package com.reelcounter.feature.settings

import com.reelcounter.core.domain.Outcome
import com.reelcounter.core.domain.auth.AuthError
import com.reelcounter.core.domain.auth.AuthState
import com.reelcounter.core.domain.profile.ProfileState
import com.reelcounter.core.model.UserProfile
import com.reelcounter.core.testing.FakeAuthRepository
import com.reelcounter.core.testing.FakeProfileRepository
import com.reelcounter.core.testing.MainDispatcherRule
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val user = UserProfile(id = "user-1", username = "sam_r", displayName = "Sam", bio = null, avatarUrl = null)
    private val auth = FakeAuthRepository(AuthState.SignedIn(userId = "user-1", email = "sam@example.com"))
    private val profiles = FakeProfileRepository(ProfileState.Loaded(user))
    // Lazy: viewModelScope must be created after MainDispatcherRule has installed the test dispatcher.
    private val viewModel by lazy { SettingsViewModel(profiles, auth) }

    @Test
    fun `shows the loaded profile and nothing while none is loaded`() = runTest {
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.profile.collect {} }
        assertEquals(user, viewModel.profile.value)

        profiles.state.value = ProfileState.None
        assertNull(viewModel.profile.value)
    }

    @Test
    fun `sign out ends the session`() {
        viewModel.signOut()
        assertEquals(listOf("signOut"), auth.calls)
        assertEquals(AuthState.SignedOut, auth.state.value)
    }

    @Test
    fun `deleting the account signs out and stays idle`() {
        viewModel.deleteAccount()
        assertEquals(listOf("deleteAccount"), auth.calls)
        assertEquals(AccountDeletion.Idle, viewModel.deletion.value)
        assertEquals(AuthState.SignedOut, auth.state.value)
    }

    @Test
    fun `a failed deletion is shown, keeps the session, and can be dismissed`() {
        auth.result = Outcome.Failure(AuthError.Network)
        viewModel.deleteAccount()

        assertEquals(AccountDeletion.Failed(AuthError.Network), viewModel.deletion.value)
        assertEquals("user-1", (auth.state.value as AuthState.SignedIn).userId)

        viewModel.dismissDeletionError()
        assertEquals(AccountDeletion.Idle, viewModel.deletion.value)
    }

    @Test
    fun `deletion shows progress and a second tap is ignored`() {
        val gate = CompletableDeferred<Unit>()
        auth.gate = gate
        viewModel.deleteAccount()
        assertEquals(AccountDeletion.Deleting, viewModel.deletion.value)

        viewModel.deleteAccount()
        assertEquals(listOf("deleteAccount"), auth.calls, "only one request goes out")

        gate.complete(Unit)
        assertEquals(AccountDeletion.Idle, viewModel.deletion.value)
    }

    @Test
    fun `dismissing without an error changes nothing`() {
        auth.gate = CompletableDeferred()
        viewModel.deleteAccount()
        viewModel.dismissDeletionError()
        assertEquals(AccountDeletion.Deleting, viewModel.deletion.value)
    }
}
