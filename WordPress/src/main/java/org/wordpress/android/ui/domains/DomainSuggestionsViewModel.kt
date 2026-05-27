package org.wordpress.android.ui.domains

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.map
import kotlinx.coroutines.CoroutineDispatcher
import org.wordpress.android.fluxc.model.SiteModel
import org.wordpress.android.fluxc.store.AccountStore
import org.wordpress.android.models.networkresource.ListState
import org.wordpress.android.modules.BG_THREAD
import org.wordpress.android.networking.restapi.WpComApiClientProvider
import org.wordpress.android.ui.domains.DomainRegistrationActivity.DomainRegistrationPurpose
import org.wordpress.android.ui.domains.DomainRegistrationActivity.DomainRegistrationPurpose.CTA_DOMAIN_CREDIT_REDEMPTION
import org.wordpress.android.ui.domains.DomainRegistrationActivity.DomainRegistrationPurpose.DOMAIN_PURCHASE
import org.wordpress.android.ui.domains.DomainRegistrationActivity.DomainRegistrationPurpose.FREE_DOMAIN_WITH_ANNUAL_PLAN
import org.wordpress.android.ui.domains.usecases.CreateCartUseCase
import org.wordpress.android.util.AppLog
import org.wordpress.android.util.AppLog.T
import org.wordpress.android.util.SiteUtils
import org.wordpress.android.util.extensions.isOnSale
import org.wordpress.android.util.helpers.Debouncer
import org.wordpress.android.viewmodel.Event
import org.wordpress.android.viewmodel.ScopedViewModel
import rs.wordpress.api.kotlin.WpComApiClient
import rs.wordpress.api.kotlin.WpRequestResult
import uniffi.wp_api.DomainSuggestion
import uniffi.wp_api.DomainSuggestionsParams
import uniffi.wp_api.Product
import uniffi.wp_api.ProductTypeFilter
import uniffi.wp_api.ProductsParams
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Named
import kotlin.properties.Delegates

class DomainSuggestionsViewModel @Inject constructor(
    private val wpComApiClientProvider: WpComApiClientProvider,
    private val accountStore: AccountStore,
    private val domainsRegistrationTracker: DomainsRegistrationTracker,
    private val debouncer: Debouncer,
    private val createCartUseCase: CreateCartUseCase,
    @Named(BG_THREAD) private val bgDispatcher: CoroutineDispatcher
) : ScopedViewModel(bgDispatcher) {
    lateinit var site: SiteModel
    lateinit var domainRegistrationPurpose: DomainRegistrationPurpose
    var products: List<Product>? = null
    private var wpComApiClient: WpComApiClient? = null

    private var isStarted = false
    private var isQueryTrackingCompleted = false

    private val _suggestions = MutableLiveData<ListState<DomainSuggestionItem>>()
    val suggestionsLiveData: LiveData<ListState<DomainSuggestionItem>> = _suggestions

    private var suggestions: ListState<DomainSuggestionItem>
            by Delegates.observable(ListState.Init()) { _, _, new ->
                _suggestions.postValue(new)
            }

    private val _selectedSuggestion = MutableLiveData<DomainSuggestionItem?>()

    val selectDomainButtonEnabledState = _selectedSuggestion.map { it is DomainSuggestionItem }

    private val _isIntroVisible = MutableLiveData(true)
    val isIntroVisible: LiveData<Boolean> = _isIntroVisible

    private val _showRedirectMessage = MutableLiveData<String?>()
    val showRedirectMessage: LiveData<String?> = _showRedirectMessage

    private val _isButtonProgressBarVisible = MutableLiveData(false)
    val isButtonProgressBarVisible: LiveData<Boolean> = _isButtonProgressBarVisible

    private val _onDomainSelected = MutableLiveData<Event<DomainProductDetails>>()
    val onDomainSelected: LiveData<Event<DomainProductDetails>> = _onDomainSelected

    private val _onFreeDomainSelected = MutableLiveData<Event<DomainProductDetails>>()
    val onFreeDomainSelected: LiveData<Event<DomainProductDetails>> = _onFreeDomainSelected

    private var searchQuery: String by Delegates.observable("") { _, oldValue, newValue ->
        if (newValue != oldValue) {
            if (isStarted && !isQueryTrackingCompleted) {
                isQueryTrackingCompleted = true
                domainsRegistrationTracker.trackDomainCreditSuggestionQueried()
            }

            debouncer.debounce(Void::class.java, {
                fetchSuggestions()
            }, SEARCH_QUERY_DELAY_MS, TimeUnit.MILLISECONDS)
        }
    }

    companion object {
        private const val SEARCH_QUERY_DELAY_MS = 250L
        private const val SUGGESTIONS_REQUEST_COUNT = 20
        private const val BLOG_DOMAIN_TLDS = "blog"
    }

    @Synchronized
    private fun getOrCreateClient(): WpComApiClient {
        val token = requireNotNull(accountStore.accessToken) {
            "WP.com access token is required"
        }
        return wpComApiClient
            ?: wpComApiClientProvider.getWpComApiClient(token)
                .also { wpComApiClient = it }
    }

    override fun onCleared() {
        debouncer.shutdown()
        createCartUseCase.clear()
        super.onCleared()
    }

    fun start(site: SiteModel, domainRegistrationPurpose: DomainRegistrationPurpose) {
        if (isStarted) {
            return
        }
        this.site = site
        this.domainRegistrationPurpose = domainRegistrationPurpose
        fetchProducts() // required for finding domains on sale
        shouldShowRedirectMessage()
        isStarted = true
    }

    private fun initializeDefaultSuggestions() {
        searchQuery = site.name
    }

    private fun shouldShowRedirectMessage() {
        if (this.domainRegistrationPurpose == DOMAIN_PURCHASE) {
            _showRedirectMessage.value = SiteUtils.getHomeURLOrHostName(site)
        }
    }

    // Network Requests

    private fun fetchProducts() {
        launch {
            val params = ProductsParams(productType = ProductTypeFilter.Domains)
            when (
                val result = getOrCreateClient()
                    .request { it.products().list(params).data }
            ) {
                is WpRequestResult.Success -> {
                    val productList = result.response.values.toList()
                    AppLog.d(T.DOMAIN_REGISTRATION, productList.toString())
                    products = productList
                    initializeDefaultSuggestions()
                }
                else -> {
                    AppLog.e(
                        T.DOMAIN_REGISTRATION,
                        "An error occurred while fetching site domains"
                    )
                    initializeDefaultSuggestions()
                }
            }
        }
    }

    private fun fetchSuggestions() {
        suggestions = ListState.Loading(suggestions)

        // Reset the selected suggestion, if list is updated
        onDomainSuggestionSelected(null)

        val currentQuery = searchQuery

        launch {
            val params = if (SiteUtils.onBloggerPlan(site)) {
                DomainSuggestionsParams(
                    query = currentQuery,
                    quantity = SUGGESTIONS_REQUEST_COUNT.toUInt(),
                    tlds = listOf(BLOG_DOMAIN_TLDS),
                )
            } else {
                DomainSuggestionsParams(
                    query = currentQuery,
                    quantity = SUGGESTIONS_REQUEST_COUNT.toUInt(),
                    onlyWordpressdotcom = false,
                    includeWordpressdotcom = false,
                    includeDotblogsubdomain = true,
                )
            }

            when (
                val result = getOrCreateClient()
                    .request { it.domains().suggestions(params).data }
            ) {
                is WpRequestResult.Success -> {
                    if (searchQuery != currentQuery) return@launch

                    result.response
                        .filterIsInstance<DomainSuggestion.Paid>()
                        .map { paid ->
                            val product = products?.firstOrNull {
                                it.productId == paid.v1.productId
                            }
                            DomainSuggestionItem(
                                domainName = paid.v1.domainName,
                                cost = paid.v1.cost,
                                isOnSale = product.isOnSale(),
                                saleCost = product?.combinedSaleCostDisplay.orEmpty(),
                                isFree = false,
                                supportsPrivacy = paid.v1.supportsPrivacy,
                                productId = paid.v1.productId.toInt(),
                                productSlug = paid.v1.productSlug,
                                vendor = paid.v1.vendor,
                                relevance = paid.v1.relevance.toFloat(),
                                isSelected = _selectedSuggestion.value?.domainName
                                    == paid.v1.domainName,
                                isCostVisible = true,
                                isFreeWithCredits = domainRegistrationPurpose(),
                                isEnabled = true
                            )
                        }
                        .sortedByDescending { it.relevance }
                        .let {
                            suggestions = ListState.Success(it)
                        }
                }
                else -> {
                    AppLog.e(
                        T.DOMAIN_REGISTRATION,
                        "An error occurred while fetching domain suggestions"
                    )
                    suggestions = ListState.Error(
                        suggestions,
                        "An error occurred while fetching domain suggestions"
                    )
                }
            }
        }
    }

    private fun domainRegistrationPurpose() = domainRegistrationPurpose == CTA_DOMAIN_CREDIT_REDEMPTION ||
                domainRegistrationPurpose == FREE_DOMAIN_WITH_ANNUAL_PLAN

    fun onDomainSuggestionSelected(selectedSuggestion: DomainSuggestionItem?) {
        _selectedSuggestion.postValue(selectedSuggestion)
        suggestions = suggestions.transform { list ->
            list.map { it.copy(isSelected = selectedSuggestion?.domainName == it.domainName) }
        }
    }

    @Suppress("UseCheckOrError")
    fun onSelectDomainButtonClicked() {
        val selectedSuggestion = _selectedSuggestion.value ?: throw IllegalStateException("Selected suggestion is null")
        when (domainRegistrationPurpose) {
            DOMAIN_PURCHASE, FREE_DOMAIN_WITH_ANNUAL_PLAN -> createCart(selectedSuggestion)
            else -> selectDomain(selectedSuggestion)
        }

        domainsRegistrationTracker.trackDomainsSearchSelectDomainTapped(site)
    }

    fun updateSearchQuery(query: String) {
        _isIntroVisible.value = query.isBlank()

        if (query.isNotBlank()) {
            searchQuery = query
        } else if (searchQuery != site.name) {
            // Only reinitialize the search query, if it has changed.
            initializeDefaultSuggestions()
        }
    }

    private fun createCart(selectedSuggestion: DomainSuggestionItem) = launch {
        AppLog.d(T.DOMAIN_REGISTRATION, "Creating cart: $selectedSuggestion")

        showLoadingButton(true)

        val event = createCartUseCase.execute(
            site,
            selectedSuggestion.productId,
            selectedSuggestion.domainName,
            selectedSuggestion.supportsPrivacy,
            false
        )

        showLoadingButton(false)

        if (event.isError) {
            AppLog.e(T.DOMAIN_REGISTRATION, "Failed cart creation: ${event.error.message}")
            // TODO Handle failed cart creation
        } else {
            AppLog.d(T.DOMAIN_REGISTRATION, "Successful cart creation: ${event.cartDetails}")
            if (domainRegistrationPurpose == FREE_DOMAIN_WITH_ANNUAL_PLAN) {
                openPlans(selectedSuggestion)
            } else {
                selectDomain(selectedSuggestion)
            }
        }
    }

    private fun openPlans(selectedSuggestion: DomainSuggestionItem) {
        val domainProductDetails = DomainProductDetails(selectedSuggestion.productId, selectedSuggestion.domainName)
        _onFreeDomainSelected.postValue(Event(domainProductDetails))
        domainsRegistrationTracker.trackDomainsPurchaseWebviewViewed(site, isSiteCreation = false)
    }

    private fun selectDomain(selectedSuggestion: DomainSuggestionItem) {
        val domainProductDetails = DomainProductDetails(selectedSuggestion.productId, selectedSuggestion.domainName)
        _onDomainSelected.postValue(Event(domainProductDetails))
        domainsRegistrationTracker.trackDomainsPurchaseWebviewViewed(site, isSiteCreation = false)
    }

    private fun showLoadingButton(isLoading: Boolean) {
        _isButtonProgressBarVisible.postValue(isLoading)
        suggestions = suggestions.transform { list ->
            list.map { it.copy(isEnabled = !isLoading) }
        }
    }
}
