package com.reelcounter.feature.auth.reset

import com.reelcounter.core.domain.Outcome
import com.reelcounter.core.domain.auth.AuthError
import com.reelcounter.core.domain.auth.PasswordIssue
import com.reelcounter.core.testing.FakeAuthRepository
import com.reelcounter.core.testing.MainDispatcherRule
import org.junit.Rule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SetNewPasswordViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val auth = FakeAuthRepository()
    private val viewModel = SetNewPasswordViewModel(auth)

    @Test
    fun `a short password is rejected before the server`() {
        viewModel.onPasswordChange("short")
        viewModel.onConfirmationChange("short")
        viewModel.save()

        assertEquals(PasswordIssue.TooShort, viewModel.uiState.value.passwordIssue)
        assertFalse(viewModel.uiState.value.mismatch)
        assertEquals(emptyList(), auth.calls)
    }

    @Test
    fun `a password over 72 bytes is rejected`() {
        val long = "é".repeat(40) // 80 bytes in UTF-8
        viewModel.onPasswordChange(long)
        viewModel.onConfirmationChange(long)
        viewModel.save()

        assertEquals(PasswordIssue.TooLong, viewModel.uiState.value.passwordIssue)
        assertEquals(emptyList(), auth.calls)
    }

    @Test
    fun `a mismatched confirmation is flagged and cleared by typing`() {
        viewModel.onPasswordChange("password1")
        viewModel.onConfirmationChange("password2")
        viewModel.save()

        assertTrue(viewModel.uiState.value.mismatch)
        assertEquals(emptyList(), auth.calls)

        viewModel.onConfirmationChange("password1")
        assertFalse(viewModel.uiState.value.mismatch)
    }

    @Test
    fun `a valid matching password completes the reset`() {
        viewModel.onPasswordChange("password1")
        viewModel.onConfirmationChange("password1")
        viewModel.save()

        assertEquals(listOf("completePasswordReset"), auth.calls)
        assertFalse(viewModel.uiState.value.isSubmitting)
        assertNull(viewModel.uiState.value.error)
    }

    @Test
    fun `a server failure is shown`() {
        auth.result = Outcome.Failure(AuthError.Network)
        viewModel.onPasswordChange("password1")
        viewModel.onConfirmationChange("password1")
        viewModel.save()

        assertEquals(AuthError.Network, viewModel.uiState.value.error)
        assertFalse(viewModel.uiState.value.isSubmitting)
    }

    @Test
    fun `cancel signs out`() {
        viewModel.cancel()
        assertEquals(listOf("signOut"), auth.calls)
    }
}
