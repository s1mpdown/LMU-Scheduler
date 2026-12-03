package dev.jett.lmuschedule.ui

import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.viewpager2.adapter.FragmentStateAdapter
import dev.jett.lmuschedule.model.Schedule

/**
 * Tier pages only (Bronze/Silver/Gold/Special Events). Past Results
 * left the pager in v1.5 — it is a header destination now, hosted by
 * MainActivity outside the pager.
 */
class TierPagerAdapter(activity: FragmentActivity) : FragmentStateAdapter(activity) {

    override fun getItemCount(): Int = Schedule.TIERS.size

    override fun createFragment(position: Int): Fragment =
        TierFragment.newInstance(Schedule.TIERS[position])

    companion object {
        /** Tab labels in pager order. */
        val TABS: List<String> = Schedule.TIERS
    }
}
