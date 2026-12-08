package app.organicmaps.routing

import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.ViewModelProvider
import app.organicmaps.MwmApplication
import app.organicmaps.R
import app.organicmaps.maplayer.MapButtonsViewModel
import app.organicmaps.maplayer.NavColumnMetrics
import app.organicmaps.sdk.Framework
import app.organicmaps.sdk.Router
import app.organicmaps.sdk.routing.RoutingController
import app.organicmaps.sdk.routing.RoutingInfo
import app.organicmaps.sdk.util.StringUtils
import app.organicmaps.sdk.util.Utils.dimen
import app.organicmaps.sdk.widgets.speedlimit.CombinedSpeedView
import app.organicmaps.sdk.widgets.speedlimit.CombinedSpeedViewController
import app.organicmaps.sdk.widgets.speedlimit.Shape
import app.organicmaps.util.UiUtils
import app.organicmaps.util.WindowInsetUtils
import app.organicmaps.widget.menu.NavMenu
import com.google.android.material.bottomsheet.BottomSheetBehavior

class NavigationController(
    activity: AppCompatActivity,
    private val onSettingsClick: () -> Unit,
    private val onVoiceSettingsClick: () -> Unit,
    onMenuSizeChangedListener: NavMenu.OnMenuSizeChangedListener,
) : NavMenu.NavMenuListener {

    private val frame: View = ActivityCompat.requireViewById(activity, R.id.navigation_frame)
    private val topFrame: ViewGroup = ViewCompat.requireViewById(frame, R.id.nav_top_frame)
    private val maneuverView: ManeuverView = ViewCompat.requireViewById(topFrame, R.id.maneuver_view)
    private val speedView: CombinedSpeedView = ViewCompat.requireViewById(topFrame, R.id.nav_speed_limit)
    private val speedController = CombinedSpeedViewController(speedView)
    private val bottomSheet: View = ViewCompat.requireViewById(frame, R.id.nav_bottom_sheet)
    private val navigationBarBackground: View = ViewCompat.requireViewById(frame, R.id.nav_bottom_sheet_nav_bar)
    private val minStartMargin = dimen(activity, R.dimen.nav_side_margin_min)

    private val speedMargin = dimen(activity, R.dimen.margin_half)
    private val mapButtonsViewModel = ViewModelProvider(activity)[MapButtonsViewModel::class.java]

    // The sheet's peek height feeds both the map widgets offset (activity) and the free space left
    // in the start column for the map buttons, so relay the callback to both.
    private val navMenu = NavMenu(activity, this) {
        onMenuSizeChangedListener.OnMenuSizeChange()
        updateNavColumnMetrics()
    }

    // Landscape phone only: the speed widget sits in the top-end corner, which the map buttons
    // beside the maneuver card have to clear.
    private val isSpeedLimitTopEnd = activity.resources.getBoolean(R.bool.nav_speed_limit_top_end)

    // True only for the edge-to-edge portrait phone layout (full-width card + full-width sheet);
    // landscape and tablets use a fixed-width floating card. Single source for every width/inset
    // branch below; MwmActivity reads the same R.bool for the status-bar icon color.
    private val isFullWidthCard = activity.resources.getBoolean(R.bool.nav_full_width_card)

    init {
        updateCurrentSpeed()
        ViewCompat.setOnApplyWindowInsetsListener(frame) { _, insets -> applyNavInsets(insets) }

        if (!isFullWidthCard) {
            // The card grows with the street name, the lane strip and the "then" tab, so the space
            // left below it has to be remeasured on every layout pass; the frame listener covers
            // rotations, inset re-dispatches and the speed widget hiding, which lays out no child.
            maneuverView.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> updateNavColumnMetrics() }
            frame.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> updateNavColumnMetrics() }
            speedView.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> updateNavColumnMetrics() }
        }
    }

    // Start column (landscape, tablets): the maneuver card sits at its top, with the speed widget
    // under it on tablets, and the ETA sheet at its bottom. Report what is free in between so the
    // map buttons can settle there when they fit.
    private fun updateNavColumnMetrics() {
        if (isFullWidthCard) {
            return
        }
        // Collapsed height only: expanding the sheet dims the map, the buttons must not jump.
        val panelHeight = navMenu.peekHeight + navigationBarBackground.height
        val isSpeedVisible = UiUtils.isVisible(speedView)
        val columnTop =
            if (!isSpeedLimitTopEnd && isSpeedVisible) speedView.bottom + speedMargin else maneuverView.bottom
        val freeHeight = frame.height - panelHeight - columnTop
        // The widget widens when a limit appears, so take its laid out width.
        val endSlotWidth = if (isSpeedLimitTopEnd && isSpeedVisible) speedView.width + 2 * speedMargin else 0
        mapButtonsViewModel.setNavColumnMetrics(NavColumnMetrics(freeHeight, panelHeight, endSlotWidth))
    }

    // Single inset pass over the nav header: pad nav_top_frame (side cutout as start, status bar as
    // top) so the card and speed limit shift together, then delegate the sheet and its strip below.
    private fun applyNavInsets(windowInsets: WindowInsetsCompat): WindowInsetsCompat {
        val insets = windowInsets.getInsets(WindowInsetUtils.TYPE_SAFE_DRAWING)
        // On RTL a start-aligned view sits on the right, so its cutout edge is insets.right.
        val isRtl = topFrame.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val sideInset = if (isRtl) insets.right else insets.left
        val startMargin = if (isFullWidthCard) sideInset else maxOf(minStartMargin, sideInset)
        // The full-width card spans both parent edges, so an end padding would shrink it; the
        // floating card layouts only need the opposite cutout cleared for the top-end speed limit.
        val endInset = if (isRtl) insets.left else insets.right
        val endPadding = if (isFullWidthCard) 0 else endInset

        // Full-width portrait card fills behind the status bar: no frame top padding; the card
        // takes the status-bar inset as internal padding (background up, content below).
        val framePaddingTop = if (isFullWidthCard) 0 else insets.top
        if (topFrame.paddingStart != startMargin || topFrame.paddingTop != framePaddingTop ||
            topFrame.paddingEnd != endPadding
        ) {
            topFrame.setPaddingRelative(startMargin, framePaddingTop, endPadding, 0)
        }
        // Clear only the status bar (matches the scrim), not the full safe inset — a tall cutout gaps.
        val statusBarTop = windowInsets.getInsets(WindowInsetsCompat.Type.statusBars()).top
        maneuverView.setFillToTop(isFullWidthCard, statusBarTop)

        applySheetTranslation(isRtl, startMargin)
        applyNavBarStrip(isRtl, startMargin, windowInsets)
        return windowInsets
    }

    // Landscape/tablet: the fixed-width sheet ignores horizontal margins, so shift it with the
    // card via translationX. The full-width portrait sheet needs no offset.
    private fun applySheetTranslation(isRtl: Boolean, startMargin: Int) {
        if (isFullWidthCard) {
            return
        }
        val translationX = (if (isRtl) -startMargin else startMargin).toFloat()
        if (bottomSheet.translationX != translationX) {
            bottomSheet.translationX = translationX
        }
    }

    // Mirror the nav-bar strip below the sheet. Height from systemBars (not TYPE_SAFE_DRAWING) so
    // the strip doesn't grow to IME height; set the raw edge margin too — setMarginStart alone can
    // go stale on re-dispatch.
    private fun applyNavBarStrip(isRtl: Boolean, startMargin: Int, windowInsets: WindowInsetsCompat) {
        val navBarLp = navigationBarBackground.layoutParams as ViewGroup.MarginLayoutParams
        // Full-width sheet → strip spans the screen; fixed-width sheet → strip mirrors its width.
        val navBarWidth =
            if (isFullWidthCard) ViewGroup.LayoutParams.MATCH_PARENT else bottomSheet.layoutParams.width
        val navBarHeight = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars()).bottom
        val navBarEdgeMargin = if (isRtl) navBarLp.rightMargin else navBarLp.leftMargin
        if (navBarLp.width != navBarWidth || navBarLp.height != navBarHeight || navBarEdgeMargin != startMargin) {
            navBarLp.width = navBarWidth
            navBarLp.height = navBarHeight
            navBarLp.marginStart = startMargin
            if (isRtl) navBarLp.rightMargin = startMargin else navBarLp.leftMargin = startMargin
            navigationBarBackground.requestLayout()
        }
    }

    fun update(info: RoutingInfo?) {
        // Track navigation uses its follow profile, which may differ from the selected router.
        val isPedestrian = Router.getRender() == Router.Pedestrian
        UiUtils.showIf(!isPedestrian, speedView)

        info ?: return

        if (isPedestrian) {
            maneuverView.updatePedestrian(info)
        } else {
            maneuverView.updateVehicle(info)
            updateSpeedLimit(info)
        }
        navMenu.update(info)
    }

    fun show(visible: Boolean) {
        if (visible && !UiUtils.isVisible(frame)) {
            collapseNavMenu()
            updateSpeedLimitSignType()
            // Seed from the built route so the panel isn't empty before the first GPS fix.
            update(RoutingController.get().cachedRoutingInfo)
        }
        UiUtils.showIf(visible, frame)
        if (!visible) {
            mapButtonsViewModel.setNavColumnMetrics(NavColumnMetrics())
        }
    }

    fun isNavMenuCollapsed(): Boolean = navMenu.bottomSheetState == BottomSheetBehavior.STATE_COLLAPSED

    fun isNavMenuHidden(): Boolean = navMenu.bottomSheetState == BottomSheetBehavior.STATE_HIDDEN

    fun collapseNavMenu() = navMenu.collapseNavBottomSheet()

    fun refresh() {
        navMenu.refreshTts()
        // Refresh navigation values on resume in case measurement units changed in Settings.
        if (RoutingController.get().isNavigating) {
            update(Framework.nativeGetRouteFollowingInfo())
        }
    }

    override fun onSettingsClicked() = onSettingsClick()

    override fun onTtsVoiceSettingsClicked() = onVoiceSettingsClick()

    override fun onStopClicked() {
        RoutingController.get().cancel()
    }

    private fun updateSpeedLimit(info: RoutingInfo) {
        updateCurrentSpeed()
        speedController.speedLimit =
            if (info.speedLimitMps > 0) StringUtils.nativeFormatSpeed(info.speedLimitMps) else null
        speedController.isAlertForced = info.isSpeedCamLimitExceeded
    }

    private fun updateSpeedLimitSignType() {
        val location = MwmApplication.from(frame.context).locationHelper.savedLocation
        val startPoint = RoutingController.get().startPoint
        val type = when {
            location != null -> Framework.nativeGetSpeedLimitSignType(location.latitude, location.longitude)
            startPoint != null -> Framework.nativeGetSpeedLimitSignType(startPoint.lat, startPoint.lon)
            else -> Framework.SpeedLimitSignType.VIENNA
        }
        speedController.shape = if (type == Framework.SpeedLimitSignType.MUTCD) Shape.Square else Shape.Circle
    }

    private fun updateCurrentSpeed() {
        val location = MwmApplication.from(frame.context).locationHelper.savedLocation
        val speedMps = if (location != null && location.hasSpeed()) location.speed.toDouble() else 0.0
        speedController.units = StringUtils.nativeGetLocalizedSpeedUnits()
        speedController.speed = StringUtils.nativeFormatSpeed(speedMps)
    }
}
