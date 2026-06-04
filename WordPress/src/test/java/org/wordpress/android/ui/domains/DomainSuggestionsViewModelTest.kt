package org.wordpress.android.ui.domains

import kotlinx.coroutines.ExperimentalCoroutinesApi
import org.assertj.core.api.Assertions.assertThat
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.mockito.Mock
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever
import org.wordpress.android.BaseUnitTest
import org.wordpress.android.fluxc.model.SiteModel
import org.wordpress.android.fluxc.network.rest.wpcom.transactions.TransactionsRestClient.CreateShoppingCartResponse
import org.wordpress.android.fluxc.store.AccountStore
import org.wordpress.android.fluxc.store.TransactionsStore.OnShoppingCartCreated
import org.wordpress.android.networking.restapi.WpComApiClientProvider
import org.wordpress.android.ui.domains.DomainRegistrationActivity.DomainRegistrationPurpose
import org.wordpress.android.ui.domains.DomainRegistrationActivity.DomainRegistrationPurpose.CTA_DOMAIN_CREDIT_REDEMPTION
import org.wordpress.android.ui.domains.DomainRegistrationActivity.DomainRegistrationPurpose.DOMAIN_PURCHASE
import org.wordpress.android.ui.domains.usecases.CreateCartUseCase
import org.wordpress.android.util.helpers.Debouncer
import rs.wordpress.api.kotlin.WpComApiClient
import rs.wordpress.api.kotlin.WpRequestResult

@ExperimentalCoroutinesApi
class DomainSuggestionsViewModelTest : BaseUnitTest() {
    @Mock
    lateinit var wpComApiClientProvider: WpComApiClientProvider

    @Mock
    lateinit var accountStore: AccountStore

    @Mock
    lateinit var wpComApiClient: WpComApiClient

    @Mock
    lateinit var debouncer: Debouncer

    @Mock
    lateinit var tracker: DomainsRegistrationTracker

    @Mock
    lateinit var createCartUseCase: CreateCartUseCase

    private lateinit var site: SiteModel
    private lateinit var domainRegistrationPurpose: DomainRegistrationPurpose
    private lateinit var viewModel: DomainSuggestionsViewModel
    private lateinit var onDomainSelectedEvents: MutableList<DomainProductDetails>

    @Before
    fun setUp() {
        site = SiteModel().also { it.name = "Test Site" }
        domainRegistrationPurpose = CTA_DOMAIN_CREDIT_REDEMPTION

        whenever(accountStore.accessToken).thenReturn("test-token")
        whenever(wpComApiClientProvider.getWpComApiClient("test-token"))
            .thenReturn(wpComApiClient)

        viewModel = DomainSuggestionsViewModel(
            wpComApiClientProvider,
            accountStore,
            tracker,
            debouncer,
            createCartUseCase,
            testDispatcher()
        )
        whenever(debouncer.debounce(any(), any(), any(), any())).thenAnswer { invocation ->
            val delayedRunnable = invocation.arguments[1] as Runnable
            delayedRunnable.run()
        }

        onDomainSelectedEvents = mutableListOf()
        viewModel.onDomainSelected.observeForever { onDomainSelectedEvents.add(it.peekContent()) }
    }

    @Suppress("UNCHECKED_CAST")
    private suspend fun mockProductsThenSuggestions() {
        whenever(wpComApiClient.request<Any>(any()))
            .thenReturn(
                WpRequestResult.Success(emptyMap<String, Any>())
                    as WpRequestResult<Any>,
                WpRequestResult.Success(emptyList<Any>())
                    as WpRequestResult<Any>,
            )
    }

    @Test
    fun `redirect message is visible when purchasing a domain at start`() {
        domainRegistrationPurpose = DOMAIN_PURCHASE
        viewModel.start(site, domainRegistrationPurpose)
        assertNotNull(viewModel.showRedirectMessage.value)
        viewModel.showRedirectMessage.value?.let { siteUrl ->
            assertNotNull(siteUrl)
        }
    }

    @Test
    fun `intro is visible at start`() {
        viewModel.start(site, domainRegistrationPurpose)
        assertNotNull(viewModel.isIntroVisible.value)
        viewModel.isIntroVisible.value?.let { isIntroVisible ->
            assert(isIntroVisible)
        }
    }

    @Test
    fun `intro is hidden when search query is not empty`() {
        viewModel.start(site, domainRegistrationPurpose)
        viewModel.updateSearchQuery("Hello World")

        assertNotNull(viewModel.isIntroVisible.value)
        viewModel.isIntroVisible.value?.let { isIntroVisible ->
            assertFalse(isIntroVisible)
        }
    }

    @Test
    fun `intro is visible when search query is empty`() {
        viewModel.start(site, domainRegistrationPurpose)
        viewModel.updateSearchQuery("Hello World")
        viewModel.updateSearchQuery("")

        assertNotNull(viewModel.isIntroVisible.value)
        viewModel.isIntroVisible.value?.let { isIntroVisible ->
            assert(isIntroVisible)
        }
    }

    @Suppress("UNCHECKED_CAST")
    @Test
    fun `domain products are fetched only at first start`() = test {
        mockProductsThenSuggestions()
        viewModel.start(site, domainRegistrationPurpose)
        viewModel.start(site, domainRegistrationPurpose)
        advanceUntilIdle()

        // Products fetch + initial suggestions fetch = 2 calls, not 4
        org.mockito.kotlin.verify(wpComApiClient, org.mockito.kotlin.times(2))
            .request<Any>(any())
    }

    @Test
    fun `clicking select domain button for credit redemption emits selected domain`() = test {
        mockProductsThenSuggestions()
        viewModel.start(site, CTA_DOMAIN_CREDIT_REDEMPTION)
        viewModel.onDomainSuggestionSelected(dummySelectedDomainSuggestionItem)
        viewModel.onSelectDomainButtonClicked()

        verifyNoInteractions(createCartUseCase)

        assertThat(onDomainSelectedEvents.last()).isEqualTo(DomainProductDetails(DUMMY_PRODUCT_ID, DUMMY_DOMAIN_NAME))
    }

    @Test
    fun `clicking select domain button for purchase calls cart creation use case and emits selected domain`() = test {
        mockProductsThenSuggestions()
        whenever(createCartUseCase.execute(site, DUMMY_PRODUCT_ID, DUMMY_DOMAIN_NAME, true, false))
            .thenReturn(dummySuccessfulOnShoppingCartCreated)

        viewModel.start(site, DOMAIN_PURCHASE)
        viewModel.onDomainSuggestionSelected(dummySelectedDomainSuggestionItem)
        viewModel.onSelectDomainButtonClicked()

        assertThat(onDomainSelectedEvents.last()).isEqualTo(DomainProductDetails(DUMMY_PRODUCT_ID, DUMMY_DOMAIN_NAME))
    }

    companion object {
        const val DUMMY_PRODUCT_ID = 1
        const val DUMMY_DOMAIN_NAME = "domainname.com"

        val dummySuccessfulOnShoppingCartCreated = OnShoppingCartCreated(
            CreateShoppingCartResponse(
                1,
                "dummy_cart_key",
                emptyList()
            )
        )

        val dummySelectedDomainSuggestionItem = DomainSuggestionItem(
            domainName = DUMMY_DOMAIN_NAME,
            cost = "$20.00",
            isOnSale = false,
            saleCost = "0.0",
            isFree = false,
            supportsPrivacy = true,
            productId = DUMMY_PRODUCT_ID,
            productSlug = null,
            vendor = null,
            relevance = 1.0f,
            isSelected = true,
            isCostVisible = true,
            isFreeWithCredits = false,
            isEnabled = true
        )
    }
}
