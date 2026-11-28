package com.reelcounter.feature.auth.reset

import androidx.lifecycle.SavedStateHandle
import com.reelcounter.core.domain.Outcome
import com.reelcounter.core.domain.auth.AuthError
import com.reelcounter.core.domain.auth.EmailIssue
import com.reelcounter.core.testing.FakeAuthRepository
import com.reelcounter.core.testing.MainDispatcherRule
import org.junit.Rule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class ForgotPasswordViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val auth = FakeAuthRepository()

    private fun viewModel(prefill: String? = null) =
        ForgotPasswordViewModel(SavedStateHandle(prefill?.let { mapOf("email" to it) } ?: emptyMap()), auth)

    @Test
    fun `email typed on the sign-in screen is prefilled`() {
        assertEquals("sam@example.com", viewModel("sam@example.com").uiState.value.email)
        assertEquals("", viewModel().uiState.value.email)
    }

    @Test
    fun `an invalid email is flagged without calling the server`() {
        val vm = viewModel()
        vm.onEmailChange("nope")
        vm.sendCode()

        assertEquals(EmailIssue.Invalid, vm.uiState.value.emailIssue)
        assertEquals(emptyList(), auth.calls)
    }

    @Test
    fun `typing clears the email issue and error`() {
        val vm = viewModel()
        vm.sendCode()
        vm.onEmailChange("s")
        assertNull(vm.uiState.value.emailIssue)
        assertNull(vm.uiState.value.error)
    }

    @Test
    fun `sending the code trims the email and reports where it went`() {
        val vm = viewModel()
        vm.onEmailChange("  sam@example.com ")
        vm.sendCode()

        val state = vm.uiState.value
        assertEquals(listOf("sendPasswordResetCode:sam@example.com"), auth.calls)
        assertEquals("sam@example.com", state.email)
        assertEquals("sam@example.com", state.codeSentTo)
        assertFalse(state.isSubmitting)

        vm.onCodeSentHandled()
        assertNull(vm.uiState.value.codeSentTo)
    }

    @Test
    fun `a server failure shows the error and does not navigate`() {
        auth.result = Outcome.Failure(AuthError.Network)
        val vm = viewModel("sam@example.com")
        vm.sendCode()

        assertEquals(AuthError.Network, vm.uiState.value.error)
        assertNull(vm.uiState.value.codeSentTo)
        assertFalse(vm.uiState.value.isSubmitting)
    }
}
