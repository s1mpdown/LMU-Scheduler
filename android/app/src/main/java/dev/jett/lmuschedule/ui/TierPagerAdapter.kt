package dev.jett.lmuschedule.ui

import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.viewpager2.adapter.FragmentStateAdapter
import dev.jett.lmuschedule.model.Schedule

/** Tier pages (Bronze/Silver/Gold/Special Events) + the Past Results page. */
class TierPagerAdapter(activity: FragmentActivity) : FragmentStateAdapter(activity) {

    override fun getItemCount(): Int = Schedule.TIERS.size + 1

    override fun createFragment(position: Int): Fragment =
        if (position < Schedule.TIERS.size) {
            TierFragment.newInstance(Schedule.TIERS[position])
        } else {
            ResultsFragment()
        }

    companion object {
        /** Tab labels in pager order. */
        val TABS: List<String> = Schedule.TIERS + "Results"
    }
}
