/////////////////////////////////////////////////////////////////////////////
//
// Project ProjectForge Community Edition
//         www.projectforge.org
//
// Copyright (C) 2001-2026 Micromata GmbH, Germany (www.micromata.com)
//
// ProjectForge is dual-licensed.
//
// This community edition is free software; you can redistribute it and/or
// modify it under the terms of the GNU General Public License as published
// by the Free Software Foundation; version 3 of the License.
//
// This community edition is distributed in the hope that it will be useful,
// but WITHOUT ANY WARRANTY; without even the implied warranty of
// MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General
// Public License for more details.
//
// You should have received a copy of the GNU General Public License along
// with this program; if not, see http://www.gnu.org/licenses/.
//
/////////////////////////////////////////////////////////////////////////////

package org.projectforge.menu.builder

import io.github.oshai.kotlinlogging.KotlinLogging
import org.projectforge.birthdaybutler.BirthdayButlerConfiguration
import org.projectforge.business.availability.ConflictingAvailabilitiesCache
import org.projectforge.business.chat.ChatUnreadCounter
import org.projectforge.business.configuration.ConfigurationService
import org.projectforge.business.fibu.*
import org.projectforge.business.fibu.datev.DatevImportService
import org.projectforge.business.fibu.kost.Kost1Dao
import org.projectforge.business.fibu.kost.Kost2Dao
import org.projectforge.business.humanresources.HRPlanningDao
import org.projectforge.business.login.Login
import org.projectforge.business.notification.NotificationDao
import org.projectforge.business.orga.ContractDao
import org.projectforge.business.orga.PostausgangDao
import org.projectforge.business.orga.PosteingangDao
import org.projectforge.business.orga.VisitorbookDao
import org.projectforge.business.sipgate.SipgateConfiguration
import org.projectforge.business.user.ProjectForgeGroup
import org.projectforge.business.user.UserRightValue
import org.projectforge.business.vacation.service.ConflictingVacationsCache
import org.projectforge.business.vacation.service.VacationMenuCounterCache
import org.projectforge.business.vacation.service.VacationService
import org.projectforge.feature.FeatureService
import org.projectforge.framework.access.AccessChecker
import org.projectforge.framework.configuration.Configuration
import org.projectforge.framework.i18n.translate
import org.projectforge.framework.persistence.api.IUserRightId
import org.projectforge.framework.persistence.api.UserRightService.*
import org.projectforge.framework.persistence.user.api.ThreadLocalUserContext
import org.projectforge.menu.Menu
import org.projectforge.menu.MenuBadge
import org.projectforge.menu.MenuConfiguration
import org.projectforge.menu.MenuItem
import org.projectforge.sms.SmsSenderConfig
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.stereotype.Component
import java.util.concurrent.CopyOnWriteArrayList

private val log = KotlinLogging.logger {}

/**
 * The menu creator contain all menu entries and provides the method [build] for building the user's customized menu.
 */
// open needed by Wicket components.
@Component
open class MenuCreator {
    internal class MenuItemDefHolder {
        /** Copy on write, see [MenuItemDef.children]. */
        internal val menuItems: MutableList<MenuItemDef> = CopyOnWriteArrayList()
        fun add(menuItem: MenuItemDef): MenuItemDef {
            if (menuItems.any { it.id == menuItem.id }) {
                log.error { "Menu item registered twice (ignoring): $this" }
                return menuItem
            }
            menuItems.add(menuItem)
            return menuItem
        }
    }

    /**
     * @param parentId Null for a top-level group (see [registerTopLevel]).
     * @param after See [registerTopLevel], only for top-level groups.
     */
    private data class PluginMenuRegistration(
        val parentId: String?,
        val menuItemDef: MenuItemDef,
        val after: String? = null,
    )

    @Autowired
    private lateinit var auftragsCache: AuftragsCache
    private var menuItemDefHolder = MenuItemDefHolder()

    @Autowired
    private lateinit var accessChecker: AccessChecker

    @Autowired
    private lateinit var notificationDao: NotificationDao

    @Autowired
    private lateinit var smsSenderConfig: SmsSenderConfig

    @Autowired
    private lateinit var birthdayButlerConfiguration: BirthdayButlerConfiguration

    @Autowired
    private lateinit var configurationService: ConfigurationService

    @Autowired
    private lateinit var sipgateConfiguration: SipgateConfiguration

    @Autowired
    private lateinit var vacationService: VacationService

    @Autowired
    private lateinit var vacationMenuCounterCache: VacationMenuCounterCache

    @Autowired
    private lateinit var conflictingVacationsCache: ConflictingVacationsCache

    @Autowired
    private lateinit var conflictingAvailabilitiesCache: ConflictingAvailabilitiesCache

    @Autowired
    private lateinit var featureService: FeatureService

    @Autowired
    private lateinit var chatUnreadCounter: ChatUnreadCounter

    private var initialized = false

    private val pluginMenuRegistrations = mutableListOf<PluginMenuRegistration>()

    /** The plugin registering menu entries right now, see [registeringPlugin]. */
    private var currentPluginId: String? = null

    /** Menu id -> id of the plugin that registered it (main and personal menu). */
    private val pluginIdByMenuId = mutableMapOf<String, String>()

    /**
     * Counts every change of the menu definitions, so the [FeatureService] knows when to rebuild its index.
     */
    @Volatile
    var modificationCount = 0
        private set

    /**
     * Plugins may register entries for the user's personal menu at the top right.
     */
    // open needed by Wicket SpringBean.
    open var personalMenuPluginEntries: MutableList<MenuItemDef> = CopyOnWriteArrayList()
        internal set

    companion object {
        /**
         * If test cases fails, try to set testCase to true.
         */
        @JvmStatic
        var testCase = false
    }

    @Synchronized
    fun refresh() {
        initialized = false
        menuItemDefHolder = MenuItemDefHolder()
        initialize()
        pluginMenuRegistrations.forEach { registration ->
            if (registration.parentId == null) {
                if (menuItemDefHolder.menuItems.none { it.id == registration.menuItemDef.id }) {
                    insertTopLevel(registration.menuItemDef, registration.after)
                }
                return@forEach
            }
            findById(registration.parentId)?.let {
                if (it.children?.any { child -> child.id == registration.menuItemDef.id } != true) {
                    it.add(registration.menuItemDef)
                }
            } ?: log.error { "Can't re-register plugin menu '${registration.menuItemDef.id}': parentId=${registration.parentId} not found." }
        }
        modificationCount++
        log.info { "Menu refreshed including ${pluginMenuRegistrations.size} plugin menu entries." }
    }

    /**
     * Runs the initialization of a plugin: the menu entries registered meanwhile belong to it (see [getPluginId]).
     */
    fun <T> registeringPlugin(pluginId: String, block: () -> T): T {
        synchronized(menuItemDefHolder) {
            currentPluginId = pluginId
        }
        try {
            return block()
        } finally {
            synchronized(menuItemDefHolder) {
                currentPluginId = null
            }
        }
    }

    /**
     * @return The id of the plugin which registered the menu entry with the given id, or null for a core entry.
     */
    fun getPluginId(menuId: String): String? {
        synchronized(menuItemDefHolder) {
            return pluginIdByMenuId[menuId]
        }
    }

    /**
     * Visits all menu entry definitions of the main menu (with the ids of their ancestors, top down) and the
     * personal menu entries of the plugins (without ancestors).
     */
    fun forEachMenuItemDef(visitor: (menuItemDef: MenuItemDef, ancestorIds: List<String>) -> Unit) {
        initialize()
        fun visit(def: MenuItemDef, ancestors: List<String>) {
            visitor(def, ancestors)
            def.children?.toList()?.forEach { visit(it, ancestors + def.id) }
        }
        menuItemDefHolder.menuItems.toList().forEach { visit(it, emptyList()) }
        personalMenuPluginEntries.toList().forEach { visitor(it, emptyList()) }
    }

    /**
     * The entries of the main menu with a page, of the core and of the plugins, top down (e.g. for the menu badge
     * and the link of a notification rule).
     */
    fun menuItemDefsWithUrl(): List<MenuItemDef> {
        initialize()
        val result = mutableListOf<MenuItemDef>()
        fun visit(def: MenuItemDef) {
            if (def.url != null) result += def
            def.children?.toList()?.forEach { visit(it) }
        }
        menuItemDefHolder.menuItems.toList().forEach { visit(it) }
        return result
    }

    private fun rememberPlugin(menuId: String) {
        currentPluginId?.let { pluginIdByMenuId[menuId] = it }
        modificationCount++
    }

    /**
     * Registers menu entry definition. It's important that a parent menu entry item definition is registered before its
     * sub menu entry items.
     *
     * @param menuItemDef
     * @return this for chaining.
     */
    fun register(parentId: String, menuItemDef: MenuItemDef) {
        synchronized(menuItemDefHolder) {
            findById(parentId)?.let {
                it.add(menuItemDef)
            } ?: log.error { "Can't add Menu ${menuItemDef.id}: parentId=$parentId not found." }
            pluginMenuRegistrations.add(PluginMenuRegistration(parentId, menuItemDef))
            rememberPlugin(menuItemDef.id)
        }
    }

    /**
     * Registers menu entry definition. It's important that a parent menu entry item definition is registered before its
     * sub menu entry items.
     *
     * @param menuItemDef
     * @return this for chaining.
     */
    fun register(parentId: MenuItemDefId, menuItemDef: MenuItemDef) {
        register(parentId.id, menuItemDef)
    }

    /**
     * Registers a group of its own in the main menu (on the top level, next to [MenuItemDefId.COMMON],
     * [MenuItemDefId.MISC] etc.), e.g. for a plugin with several pages. Its entries are registered afterwards with
     * [register] (parent id: the id of the group).
     *
     * Called inside [registeringPlugin] (as [org.projectforge.plugins.core.AbstractPlugin.initialize] is), the group and
     * its entries belong to the plugin: switched off with it (plugin not active, `projectforge.features.disabled=<plugin
     * id>` or `=<group id>`, see [FeatureService]).
     *
     * A group without url is shown only if one of its entries is visible for the user (see [Menu.postProcess]), so
     * the access checks stay at the entries. [MenuItemDef.checkAccess], [MenuItemDef.requiredGroups] etc. of the group
     * itself hide the whole group.
     *
     * @param menuItemDef The group, with a unique id (e.g. `CVE_PILOT`) and the i18n key of its title.
     * @param after Id of the top-level group to place it behind (e.g. [MenuItemDefId.REPORTING]'s id). Null (or an
     * unknown id) places it at the end, but before [MenuItemDefId.MISC], which stays the last group of the core. Several
     * groups placed at the same position keep the order of their registration.
     * @return The registered group, or the already registered menu entry with the same id (logged as error).
     */
    @JvmOverloads
    fun registerTopLevel(menuItemDef: MenuItemDef, after: String? = null): MenuItemDef {
        initialize()
        synchronized(menuItemDefHolder) {
            findById(menuItemDef.id)?.let { existing ->
                log.error { "Can't add top-level menu '${menuItemDef.id}': a menu entry with this id is already registered." }
                return existing
            }
            insertTopLevel(menuItemDef, after)
            pluginMenuRegistrations.add(PluginMenuRegistration(null, menuItemDef, after))
            rememberPlugin(menuItemDef.id)
            return menuItemDef
        }
    }

    /**
     * See [registerTopLevel].
     */
    fun registerTopLevel(menuItemDef: MenuItemDef, after: MenuItemDefId): MenuItemDef {
        return registerTopLevel(menuItemDef, after.id)
    }

    private fun insertTopLevel(menuItemDef: MenuItemDef, after: String?) {
        val menuItems = menuItemDefHolder.menuItems
        var index = -1
        if (after != null) {
            index = menuItems.indexOfFirst { it.id == after }
            if (index < 0) {
                log.warn { "Top-level menu '$after' not found for placing '${menuItemDef.id}' behind it, placing it at the end." }
            } else {
                index++
                // Behind the groups placed there before, so the order of registration is kept.
                while (index < menuItems.size && isTopLevelRegistration(menuItems[index].id, after)) {
                    index++
                }
            }
        }
        if (index < 0) {
            index = menuItems.indexOfFirst { it.id == MenuItemDefId.MISC.id }.takeIf { it >= 0 } ?: menuItems.size
        }
        menuItems.add(index, menuItemDef)
    }

    private fun isTopLevelRegistration(id: String, after: String): Boolean {
        return pluginMenuRegistrations.any { it.parentId == null && it.after == after && it.menuItemDef.id == id }
    }

    /**
     * Registers menu entry definition. It's important that a parent menu entry item definition is registered before its
     * sub menu entry items.
     *
     * @param menuItemDef
     * @return this for chaining.
     */
    private fun add(parent: MenuItemDef, menuItemDef: MenuItemDef): MenuItemDef {
        if (findById(parent, menuItemDef.id) != null) {
            throw IllegalArgumentException(("Duplicated menu ID '${menuItemDef.id}' for entry '${menuItemDef.i18nKey}'"))
        }
        parent.add(menuItemDef)
        return menuItemDef
    }

    fun findById(menuItemDefId: MenuItemDefId): MenuItemDef? {
        return findById(menuItemDefId.id)
    }

    fun findById(id: String): MenuItemDef? {
        initialize()
        menuItemDefHolder.menuItems.forEach {
            if (it.id == id)
                return it
            val menuItemDef = findById(it, id)
            if (menuItemDef != null)
                return menuItemDef
        }
        return null
    }

    private fun findById(parent: MenuItemDef, id: String): MenuItemDef? {
        parent.children?.forEach {
            if (it.id == id)
                return it
            val menuItemDef = findById(it, id)
            if (menuItemDef != null)
                return menuItemDef
        }
        return null
    }

    fun findByNameOrId(str: String?): MenuItemDef? {
        str ?: return null
        initialize()
        menuItemDefHolder.menuItems.forEach {
            if (it.id == str || translate(it.i18nKey) == str)
                return it
            val menuItemDef = findByNameOrId(it, str)
            if (menuItemDef != null)
                return menuItemDef
        }
        return null
    }

    private fun findByNameOrId(parent: MenuItemDef, id: String): MenuItemDef? {
        parent.children?.forEach {
            if (it.id == id)
                return it
            val menuItemDef = findByNameOrId(it, id)
            if (menuItemDef != null)
                return menuItemDef
        }
        return null
    }

    @Synchronized
    private fun initialize() {
        if (initialized)
            return
        initialized = true
        log.info { "Creating the master menu." }
        if (!this::configurationService.isInitialized) {
            if (testCase) {
                menuItemDefHolder.add(MenuItemDef(MenuItemDefId.COMMON))
                return // This should only occur in test cases.
            }
            log.error { "Oups, shouldn't occur. Spring bean not correctly initialized." }
        }
        //////////////////////////////////////
        //
        // COMMON
        //
        val commonMenu = menuItemDefHolder.add(MenuItemDef(MenuItemDefId.COMMON))
            .add(MenuItemDef(MenuItemDefId.CALENDAR))
            .add(MenuItemDef(MenuItemDefId.CALENDAR_LIST))
            .add(
                MenuItemDef(MenuItemDefId.VACATION,
                    badgeCounter = { vacationMenuCounterCache.getOpenLeaveApplicationsForUser(ThreadLocalUserContext.loggedInUser) })
            )
            .add(
                MenuItemDef(MenuItemDefId.AVAILABILITY,
                    // The own entries none of whose substitutes is on duty on a day.
                    badgeCounter = {
                        conflictingAvailabilitiesCache.numberOfConflicts(ThreadLocalUserContext.loggedInUserId)
                    })
            )
            .add(MenuItemDef(MenuItemDefId.CHAT, badgeCounter = { chatUnreadCounter.countUnread() }))
            .add(MenuItemDef(MenuItemDefId.BOOK_LIST))
            .add(MenuItemDef(MenuItemDefId.ADDRESSBOOK_LIST))
            .add(MenuItemDef(MenuItemDefId.ADDRESS_LIST))
        if (sipgateConfiguration.isConfigured()) {
            commonMenu.add(MenuItemDef(MenuItemDefId.PHONE_CALL))
        }
        if (smsSenderConfig.isSmsConfigured()) {
            commonMenu.add(MenuItemDef(MenuItemDefId.SEND_SMS))
        }
        commonMenu.add(MenuItemDef(MenuItemDefId.SEARCH))

        //////////////////////////////////////
        //
        // Project management
        //
        menuItemDefHolder.add(MenuItemDef(MenuItemDefId.PROJECT_MANAGEMENT))
            .add(MenuItemDef(MenuItemDefId.TASK_TREE))
            .add(MenuItemDef(MenuItemDefId.TIMESHEET_LIST))
            .add(MenuItemDef(MenuItemDefId.MONTHLY_EMPLOYEE_REPORT))
            .add(MenuItemDef(MenuItemDefId.PERSONAL_STATISTICS))
            .add(
                MenuItemDef(
                    MenuItemDefId.HR_VIEW,
                    requiredUserRightId = HRPlanningDao.USER_RIGHT_ID, requiredUserRightValues = READONLY_READWRITE
                )
            )
            .add(MenuItemDef(MenuItemDefId.HR_PLANNING_LIST))
            .add(MenuItemDef(MenuItemDefId.GANTT))
            .add(
                MenuItemDef(MenuItemDefId.ORDER_LIST,
                    checkAccess =
                    {
                        hasRight(AuftragDao.USER_RIGHT_ID, *READONLY_PARTLYREADWRITE_READWRITE) &&
                                !isInGroup(*FIBU_ORGA_GROUPS) // Orderbook is shown under menu FiBu for FiBu users
                    },
                    badgeCounter = {
                        if (isInGroup(*FIBU_ORGA_GROUPS))
                            auftragsCache.getToBeInvoicedCounter()
                        else
                            0
                    })
            )
            // Requires what the order book requires: the statistics show nothing but the orders the user may see.
            .add(
                MenuItemDef(MenuItemDefId.ORDER_STATISTICS,
                    checkAccess =
                    {
                        hasRight(AuftragDao.USER_RIGHT_ID, *READONLY_PARTLYREADWRITE_READWRITE) &&
                                !isInGroup(*FIBU_ORGA_GROUPS) // Shown under menu FiBu for FiBu users
                    })
            )
            .add(MenuItemDef(MenuItemDefId.MY_SCRIPT_LIST))


        //////////////////////////////////////
        //
        // Human resources
        //
        menuItemDefHolder.add(
            MenuItemDef(MenuItemDefId.HR,
                checkAccess =
                { isInGroup(ProjectForgeGroup.HR_GROUP) })
        )
            .add(
                MenuItemDef(
                    MenuItemDefId.EMPLOYEE_LIST,
                    requiredUserRightId = EmployeeDao.USER_RIGHT_ID, requiredUserRightValues = READONLY_READWRITE
                )
            )
            .add(
                MenuItemDef(
                    MenuItemDefId.EMPLOYEE_SALARY_LIST,
                    requiredUserRightId = EmployeeSalaryDao.USER_RIGHT_ID, requiredUserRightValues = READONLY_READWRITE
                )
            )
            .add(
                MenuItemDef(
                    MenuItemDefId.EMPLOYEE_LEAVE_ACCOUNT_ENTRIES,
                    requiredUserRightId = EmployeeDao.USER_RIGHT_ID, requiredUserRightValues = READONLY_READWRITE
                )
            )

        //////////////////////////////////////
        //
        // Financial and administrative
        //
        val fibuMenu = menuItemDefHolder.add(
            MenuItemDef(MenuItemDefId.FIBU,
                // Order book users (PM_ORDER_BOOK) also reach this submenu - only for the read-only,
                // order-filtered outgoing invoice list below; every other entry keeps its own check.
                checkAccess = {
                    isInGroup(*FIBU_ORGA_GROUPS) ||
                            hasRight(AuftragDao.USER_RIGHT_ID, *READONLY_PARTLYREADWRITE_READWRITE)
                })
        )
            .add(
                MenuItemDef(MenuItemDefId.OUTGOING_INVOICE_LIST,
                    checkAccess = {
                        hasRight(RechnungDao.USER_RIGHT_ID, *READONLY_READWRITE) ||
                                isInGroup(ProjectForgeGroup.CONTROLLING_GROUP) ||
                                // Read-only list of the invoices linked to orders the user may see
                                // (see RechnungDao's per-row select access for order book users).
                                hasRight(AuftragDao.USER_RIGHT_ID, *READONLY_PARTLYREADWRITE_READWRITE)
                    })
            )
            .add(
                MenuItemDef(MenuItemDefId.INCOMING_INVOICE_LIST,
                    checkAccess = {
                        hasRight(EingangsrechnungDao.USER_RIGHT_ID, *READONLY_READWRITE) ||
                                isInGroup(ProjectForgeGroup.CONTROLLING_GROUP)
                    })
            )
            .add(
                MenuItemDef(MenuItemDefId.CURRENCY_PAIR_LIST,
                    checkAccess = {
                        hasRight(CurrencyPairDao.USER_RIGHT_ID, *READONLY_READWRITE) ||
                                isInGroup(ProjectForgeGroup.CONTROLLING_GROUP)
                    })
            )
        // Not tied to isCostConfigured: customers and projects work without cost units (free numbers, see
        // NumberRangeService).
        fibuMenu.add(
            MenuItemDef(MenuItemDefId.CUSTOMER_LIST,
                checkAccess = {
                    isInGroup(ProjectForgeGroup.FINANCE_GROUP, ProjectForgeGroup.CONTROLLING_GROUP) ||
                            hasRight(KundeDao.USER_RIGHT_ID, *READONLY_READWRITE)
                })
        )
            .add(
                MenuItemDef(MenuItemDefId.PROJECT_LIST,
                    checkAccess = {
                        hasRight(ProjektDao.USER_RIGHT_ID, *READONLY_READWRITE) ||
                                isInGroup(ProjectForgeGroup.CONTROLLING_GROUP)
                    })
            )
        // Not tied to isCostConfigured: groups of free-text customers make sense without customer entities.
        fibuMenu.add(
            MenuItemDef(MenuItemDefId.CUSTOMER_GROUPS,
                checkAccess = { isInGroup(ProjectForgeGroup.FINANCE_GROUP, ProjectForgeGroup.CONTROLLING_GROUP) })
        )

        // MenuNewCounterOrder, tooltip = "menu.fibu.orderbook.htmlSuffixTooltip"
        fibuMenu.add(
            MenuItemDef(MenuItemDefId.ORDER_LIST,
                requiredGroups = FIBU_ORGA_GROUPS,
                badgeCounter =
                { auftragsCache.getToBeInvoicedCounter() })
        )
        fibuMenu.add(
            MenuItemDef(MenuItemDefId.ORDER_STATISTICS,
                requiredGroups = FIBU_ORGA_GROUPS,
                checkAccess = { hasRight(AuftragDao.USER_RIGHT_ID, *READONLY_PARTLYREADWRITE_READWRITE) })
        )
        fibuMenu.add(
            MenuItemDef(MenuItemDefId.E_INVOICE_CHECKER,
                // Also open to order-book users: the checker only parses an uploaded file and exposes
                // no ProjectForge data (see EInvoiceCheckerRest.checkAccess).
                checkAccess = {
                    isInGroup(*FIBU_ORGA_GROUPS) ||
                            hasRight(AuftragDao.USER_RIGHT_ID, *READONLY_PARTLYREADWRITE_READWRITE)
                })
        )

        //////////////////////////////////////
        //
        // COST
        //
        menuItemDefHolder.add(
            MenuItemDef(MenuItemDefId.COST, requiredGroups = FIBU_ORGA_HR_GROUPS,
                checkAccess =
                { Configuration.instance.isCostConfigured })
        )
            .add(
                MenuItemDef(MenuItemDefId.ACCOUNT_LIST,
                    checkAccess =
                    {
                        hasRight(KontoDao.USER_RIGHT_ID, *READONLY_READWRITE) ||
                                isInGroup(ProjectForgeGroup.CONTROLLING_GROUP)
                    })
            )
            .add(
                MenuItemDef(MenuItemDefId.COST1_LIST,
                    checkAccess =
                    {
                        hasRight(Kost1Dao.USER_RIGHT_ID, *READONLY_READWRITE) ||
                                isInGroup(ProjectForgeGroup.CONTROLLING_GROUP)
                    })
            )
            .add(
                MenuItemDef(MenuItemDefId.COST2_LIST,
                    checkAccess =
                    {
                        hasRight(Kost2Dao.USER_RIGHT_ID, *READONLY_READWRITE) ||
                                isInGroup(ProjectForgeGroup.CONTROLLING_GROUP)
                    })
            )
            .add(
                MenuItemDef(MenuItemDefId.COST_SEARCH,
                    checkAccess =
                        {
                            hasRight(Kost2Dao.USER_RIGHT_ID, *READONLY_READWRITE) ||
                                    isInGroup(ProjectForgeGroup.CONTROLLING_GROUP)
                        })
            )
            .add(
                MenuItemDef(MenuItemDefId.COST2_TYPE_LIST,
                    checkAccess =
                    {
                        hasRight(Kost2Dao.USER_RIGHT_ID, *READONLY_READWRITE) ||
                                isInGroup(ProjectForgeGroup.CONTROLLING_GROUP)
                    })
            )

        //////////////////////////////////////
        //
        // REPORTING
        //
        val reportingMenu = menuItemDefHolder.add(
            MenuItemDef(MenuItemDefId.REPORTING,
                checkAccess = {
                    isInGroup(*FIBU_ORGA_HR_GROUPS)
                })
        )
            .add(
                MenuItemDef(
                    MenuItemDefId.SCRIPT_LIST,
                    requiredGroups = arrayOf(ProjectForgeGroup.FINANCE_GROUP, ProjectForgeGroup.CONTROLLING_GROUP)
                )
            )
            .add(
                MenuItemDef(
                    MenuItemDefId.REPORT_OBJECTIVES,
                    requiredGroups = arrayOf(ProjectForgeGroup.FINANCE_GROUP, ProjectForgeGroup.CONTROLLING_GROUP)
                )
            )
        // Only visible if cost is configured:
        reportingMenu.add(
            MenuItemDef(MenuItemDefId.ACCOUNTING_RECORD_LIST,
                requiredGroups = arrayOf(ProjectForgeGroup.FINANCE_GROUP, ProjectForgeGroup.CONTROLLING_GROUP),
                checkAccess =
                { Configuration.instance.isCostConfigured })
        )
            .add(
                MenuItemDef(MenuItemDefId.DATEV_IMPORT,
                    requiredUserRightId = DatevImportService.USER_RIGHT_ID,
                    requiredUserRightValues = arrayOf(UserRightValue.TRUE),
                    checkAccess =
                    { Configuration.instance.isCostConfigured })
            )
            .add(
                MenuItemDef(MenuItemDefId.KOST2_REALLOCATION,
                    requiredGroups = arrayOf(ProjectForgeGroup.FINANCE_GROUP),
                    checkAccess =
                    { Configuration.instance.isCostConfigured })
            )

        //////////////////////////////////////
        //
        // ORGA
        //
        val orgaMenu =
            menuItemDefHolder.add(
                MenuItemDef(
                    MenuItemDefId.ORGA,
                    requiredGroups = FIBU_ORGA_HR_GROUPS
                )
            )
        orgaMenu
            .add(
                MenuItemDef(
                    MenuItemDefId.OUTBOX_LIST,
                    requiredUserRightId = PostausgangDao.USER_RIGHT_ID, requiredUserRightValues = READONLY_READWRITE
                )
            )
            .add(
                MenuItemDef(
                    MenuItemDefId.INBOX_LIST,
                    requiredUserRightId = PosteingangDao.USER_RIGHT_ID, requiredUserRightValues = READONLY_READWRITE
                )
            )
            .add(
                MenuItemDef(
                    MenuItemDefId.CONTRACTS,
                    requiredUserRightId = ContractDao.USER_RIGHT_ID, requiredUserRightValues = READONLY_READWRITE
                )
            )
            .add(
                MenuItemDef(
                    MenuItemDefId.VISITORBOOK,
                    requiredUserRightId = VisitorbookDao.USER_RIGHT_ID, requiredUserRightValues = READONLY_READWRITE
                )
            )
        if (birthdayButlerConfiguration.isConfigured()) {
            orgaMenu.add(
                MenuItemDef(
                    MenuItemDefId.BIRTHDAY_BUTLER,
                    requiredGroups = arrayOf(ProjectForgeGroup.ORGA_TEAM, ProjectForgeGroup.HR_GROUP)
                )
            )
        }

        //////////////////////////////////////
        //
        // ADMINISTRATION
        //
        val adminMenu =
            menuItemDefHolder.add(MenuItemDef(MenuItemDefId.ADMINISTRATION, visibleForRestrictedUsers = true))
        adminMenu
            .add(MenuItemDef(MenuItemDefId.MY_ACCOUNT))
            .add(MenuItemDef(MenuItemDefId.CUSTOMIZE_MENU))
            .add(MenuItemDef(MenuItemDefId.MY_2FA_SETUP))
            .add(
                MenuItemDef(MenuItemDefId.VACATION_ACCOUNT,
                    badgeCounter = {
                        conflictingVacationsCache.numberOfConflicts(ThreadLocalUserContext.loggedInUserId!!)
                    },
                    checkAccess = {
                        vacationService.hasAccessToVacationService(ThreadLocalUserContext.loggedInUser, false)
                    })
            )
            .add(
                MenuItemDef(MenuItemDefId.CHANGE_PASSWORD,
                    checkAccess =
                    {
                        // The visibility of this menu entry is evaluated by the login handler implementation.
                        Login.getInstance().isPasswordChangeSupported(ThreadLocalUserContext.loggedInUser)
                    })
            )
            .add(
                MenuItemDef(MenuItemDefId.CHANGE_WLAN_PASSWORD,
                    checkAccess =
                    {
                        // The visibility of this menu entry is evaluated by the login handler implementation.
                        Login.getInstance().isWlanPasswordChangeSupported(ThreadLocalUserContext.loggedInUser)
                    })
            )
            .add(MenuItemDef(MenuItemDefId.USER_LIST)) // Visible for all.
            .add(MenuItemDef(MenuItemDefId.GROUP_LIST)) // Visible for all.
            .add(MenuItemDef(MenuItemDefId.ACCESS_LIST)) // Visible for all.
            .add(MenuItemDef(MenuItemDefId.SYSTEM, requiredGroups = arrayOf(ProjectForgeGroup.ADMIN_GROUP)))

        adminMenu
            // The admin log viewer is a tab of the system dashboard (?tab=logs).
            .add(MenuItemDef(MenuItemDefId.ADMIN_ERRORS, requiredGroups = arrayOf(ProjectForgeGroup.ADMIN_GROUP)))
            // The rules of the notification system (NotificationRuleDao: admins and finance).
            .add(
                MenuItemDef(
                    MenuItemDefId.NOTIFICATION_RULE_LIST,
                    requiredGroups = arrayOf(ProjectForgeGroup.ADMIN_GROUP, ProjectForgeGroup.FINANCE_GROUP),
                )
            )
            // Finance and controlling maintain the finance parameters (ConfigurationParam.getEditors).
            .add(
                MenuItemDef(
                    MenuItemDefId.CONFIGURATION,
                    requiredGroups = arrayOf(
                        ProjectForgeGroup.ADMIN_GROUP,
                        ProjectForgeGroup.FINANCE_GROUP,
                        ProjectForgeGroup.CONTROLLING_GROUP,
                    )
                )
            )
            .add(
                MenuItemDef(
                    MenuItemDefId.PLUGIN_ADMIN,
                    requiredGroups = arrayOf(ProjectForgeGroup.ADMIN_GROUP)
                )
            )
            .add(
                MenuItemDef(
                    MenuItemDefId.JOB_MONITOR,
                    requiredGroups = arrayOf(ProjectForgeGroup.ADMIN_GROUP, ProjectForgeGroup.FINANCE_GROUP)
                )
            )
            .add(MenuItemDef(MenuItemDefId.API_KEYS_ADMIN, requiredGroups = arrayOf(ProjectForgeGroup.ADMIN_GROUP)))


        //////////////////////////////////////
        //
        // MISC
        //
        menuItemDefHolder.add(MenuItemDef(MenuItemDefId.MISC))
            .add(MenuItemDef(MenuItemDefId.POLL))
    }

    /**
     * Builds the user's menu.
     */
    fun build(menuCreatorContext: MenuCreatorContext): Menu {
        initialize()
        val menu = Menu()
        // The pending notifications of the user, counted at the menu items of their rules (NotificationRuleDO.menuBadge).
        val notificationCounts = menuCreatorContext.user.id?.let { notificationDao.countByMenuBadge(it) }.orEmpty()
        menuItemDefHolder.menuItems.forEach { menuItemDef ->
            menu.add(build(null, menuItemDef, menuCreatorContext, notificationCounts))
        }
        menu.postProcess()
        return menu
    }

    private fun build(
        parent: MenuItem?,
        menuItemDef: MenuItemDef,
        menuCreatorContext: MenuCreatorContext,
        notificationCounts: Map<String, Int>,
    ): MenuItem? {
        if (!featureService.isEnabled(menuItemDef)) {
            // Switched off for everybody (projectforge.features.*, or plugin not active).
            return null
        }
        if (!MenuConfiguration.instance.isVisible(menuItemDef)) {
            // Not visible for the user (groups customized in projectforge.properties).
            return null
        }
        if (!checkAccess(menuCreatorContext, menuItemDef))
            return null // No access
        val menuItem = menuItemDef.createMenu(parent, menuCreatorContext)
        notificationCounts[menuItemDef.id]?.takeIf { it > 0 }?.let { count ->
            val badge = menuItem.badge ?: MenuBadge(0, style = "danger").also { menuItem.badge = it }
            badge.counter = (badge.counter ?: 0) + count
        }

        parent?.add(menuItem)
        menuItemDef.children?.forEach { childMenuItemDef ->
            build(menuItem, childMenuItemDef, menuCreatorContext, notificationCounts)
        }
        return menuItem
    }

    private fun checkAccess(menuBuilderContext: MenuCreatorContext, menuItemDef: MenuItemDef): Boolean {
        if (menuItemDef.checkAccess?.invoke() == false)
            return false
        if (accessChecker.isRestrictedUser && !menuItemDef.visibleForRestrictedUsers)
            return false
        if (!menuItemDef.requiredGroups.isNullOrEmpty() && !isInGroup(
                menuBuilderContext,
                menuItemDef.requiredGroups!!
            )
        ) {
            return false
        }
        var userRightId = menuItemDef.requiredUserRightId
        if (userRightId != null && !hasRight(menuBuilderContext, userRightId, menuItemDef.requiredUserRightValues)) {
            return false
        }
        return true
    }

    private fun hasRight(
        menuBuilderContext: MenuCreatorContext,
        rightId: IUserRightId,
        values: Array<UserRightValue>?
    ): Boolean {
        if (values.isNullOrEmpty()) {
            log.warn { "Can't check user right '$rightId' against null values." }
            return false
        }
        return accessChecker.hasRight(menuBuilderContext.user, rightId, false, *values)
    }

    private fun hasRight(rightId: IUserRightId, vararg values: UserRightValue): Boolean {
        return accessChecker.hasLoggedInUserRight(rightId, false, *values)
    }

    private fun isInGroup(menuBuilderContext: MenuCreatorContext, groups: Array<ProjectForgeGroup>): Boolean {
        return accessChecker.isUserMemberOfGroup(menuBuilderContext.user, *groups)
    }

    private fun isInGroup(vararg groups: ProjectForgeGroup): Boolean {
        return accessChecker.isLoggedInUserMemberOfGroup(*groups)
    }

    /**
     * @param featureRestPaths See [MenuItemDef.featureRestPaths].
     * @param badgeCounter See [MenuItemDef.badgeCounter].
     * @param badgeTooltipKey Only for entries of the main menu (personal entries show no tooltip).
     */
    fun registerPluginMenu(
        id: String,
        i18nLabelKey: String,
        link: String,
        featureRestPaths: List<String> = emptyList(),
        badgeCounter: (() -> Int?)? = null,
        badgeTooltipKey: String? = null,
    ) {
        val menuItemDef = MenuItemDef(
            id = id,
            i18nKey = i18nLabelKey,
            url = link,
            badgeCounter = badgeCounter,
            badgeTooltipKey = badgeTooltipKey,
        )
        menuItemDef.featureRestPaths = featureRestPaths
        synchronized(menuItemDefHolder) {
            personalMenuPluginEntries.add(menuItemDef)
            rememberPlugin(id)
        }
    }
}
