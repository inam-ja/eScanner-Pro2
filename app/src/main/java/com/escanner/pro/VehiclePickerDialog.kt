package com.escanner.pro

import android.app.Dialog
import android.content.Context
import android.graphics.Typeface
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog

object VehiclePickerDialog {

    fun show(
        context: Context,
        catalog: List<VehicleProfile>,
        currentVehicle: VehicleProfile?,
        allowCancel: Boolean,
        onSelected: (VehicleProfile) -> Unit
    ): Dialog {
        var activeCategory = currentVehicle?.category ?: "car"
        var filtered: List<VehicleProfile> = emptyList()
        var customMode = false

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Palette.BG)
        }

        // Native dark branded header with user's eScanner Pro logo
        val hdr = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Palette.HEADER_BG)
            setPadding(UiKit.dp(context, 14), UiKit.dp(context, 12), UiKit.dp(context, 14), UiKit.dp(context, 12))
        }
        val heroImg = ImageView(context).apply {
            setImageResource(R.drawable.ic_logo_hero)
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = UiKit.flatBox(context, Palette.CARBON, Palette.BLUE, 1, 8)
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(UiKit.dp(context, 52), UiKit.dp(context, 52)).apply {
                marginEnd = UiKit.dp(context, 12)
            }
        }
        val hdrText = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        hdrText.addView(TextView(context).apply {
            text = "eScanner Pro V1.0"
            setTextColor(Palette.TEXT_LIGHT)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.DEFAULT_BOLD
        })
        hdrText.addView(TextView(context).apply {
            text = "Choose your Indian Car or Bike (${catalog.size} profiles)"
            setTextColor(Palette.TEXT_LIGHT_SUB)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        })
        hdr.addView(heroImg)
        hdr.addView(hdrText)
        root.addView(hdr)

        // Accent bar
        root.addView(View(context).apply {
            setBackgroundColor(Palette.BLUE)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiKit.dp(context, 3))
        })

        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(UiKit.dp(context, 12), UiKit.dp(context, 10), UiKit.dp(context, 12), UiKit.dp(context, 10))
        }
        root.addView(body)

        // Segmented Category Bar (Cars vs Bikes vs Custom)
        val segRow = UiKit.rowContainer(context, 6, 8)
        lateinit var carTab: TextView
        lateinit var bikeTab: TextView
        lateinit var customTab: TextView
        lateinit var searchInput: EditText
        lateinit var listView: ListView
        lateinit var emptyStateTxt: TextView
        lateinit var customScroll: ScrollView
        var dialogRef: Dialog? = null

        class RowHolder(val title: TextView, val specs: TextView, val conn: TextView)

        val listAdapter = object : ArrayAdapter<VehicleProfile>(context, 0, mutableListOf()) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val item = getItem(position)!!
                val row: LinearLayout
                val holder: RowHolder
                if (convertView is LinearLayout && convertView.tag is RowHolder) {
                    row = convertView
                    holder = convertView.tag as RowHolder
                } else {
                    val tvTitle = TextView(context).apply {
                        setTextColor(Palette.TEXT_DARK)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                        typeface = Typeface.DEFAULT_BOLD
                    }
                    val tvSpecs = TextView(context).apply {
                        setTextColor(Palette.TEXT_MUTED)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        setPadding(0, UiKit.dp(context, 2), 0, 0)
                    }
                    val tvConn = TextView(context).apply {
                        setTextColor(Palette.BLUE)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                        typeface = Typeface.DEFAULT_BOLD
                        setPadding(0, UiKit.dp(context, 2), 0, 0)
                    }
                    holder = RowHolder(tvTitle, tvSpecs, tvConn)
                    row = LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(UiKit.dp(context, 12), UiKit.dp(context, 10), UiKit.dp(context, 12), UiKit.dp(context, 10))
                        addView(tvTitle)
                        addView(tvSpecs)
                        addView(tvConn)
                        tag = holder
                    }
                }
                val isCurrent = currentVehicle?.id == item.id
                row.background = UiKit.accentCardDrawable(
                    context,
                    if (isCurrent) Palette.BLUE_BG else Palette.SURFACE,
                    if (isCurrent) Palette.BLUE else Palette.BORDER,
                    if (isCurrent) Palette.BLUE else null,
                    6
                )
                holder.title.text = "${item.brand} ${item.model} (${item.years})"
                holder.specs.text = "${item.engine} • ${item.cylinders}-Cyl ${item.fuel} • ${item.injection}"
                holder.conn.text = item.connector
                return row
            }
        }

        fun refreshList() {
            val q = searchInput.text?.toString()?.trim()?.lowercase() ?: ""
            filtered = catalog.filter { v ->
                v.category == activeCategory && (q.isEmpty() ||
                    "${v.brand} ${v.model} ${v.engine} ${v.fuel} ${v.years}".lowercase().contains(q))
            }
            listAdapter.clear()
            listAdapter.addAll(filtered)
            listAdapter.notifyDataSetChanged()
            emptyStateTxt.visibility = if (!customMode && filtered.isEmpty()) View.VISIBLE else View.GONE
        }

        fun updateTabs() {
            fun styleTab(tv: TextView, active: Boolean) {
                UiKit.updateButtonBg(
                    tv,
                    if (active) Palette.BLUE else Palette.SURFACE,
                    if (active) Palette.BLUE else Palette.BORDER
                )
                tv.setTextColor(if (active) Palette.TEXT_LIGHT else Palette.TEXT_DARK)
            }
            styleTab(carTab, !customMode && activeCategory == "car")
            styleTab(bikeTab, !customMode && activeCategory == "bike")
            styleTab(customTab, customMode)
            searchInput.visibility = if (customMode) View.GONE else View.VISIBLE
            listView.visibility = if (customMode) View.GONE else View.VISIBLE
            if (customMode) emptyStateTxt.visibility = View.GONE
            customScroll.visibility = if (customMode) View.VISIBLE else View.GONE
            if (!customMode) refreshList()
        }

        carTab = UiKit.rippleButton(context, "Cars (India)", Palette.BLUE) {
            val changed = customMode || activeCategory != "car"
            customMode = false; activeCategory = "car"
            if (changed && !searchInput.text.isNullOrEmpty()) searchInput.setText("")
            updateTabs()
        }
        bikeTab = UiKit.rippleButton(context, "Bikes / 2W", Palette.SURFACE, Palette.TEXT_DARK, Palette.BORDER) {
            val changed = customMode || activeCategory != "bike"
            customMode = false; activeCategory = "bike"
            if (changed && !searchInput.text.isNullOrEmpty()) searchInput.setText("")
            updateTabs()
        }
        customTab = UiKit.rippleButton(context, "Custom", Palette.SURFACE, Palette.TEXT_DARK, Palette.BORDER) {
            customMode = true; updateTabs()
        }
        UiKit.addRowWeightedWrap(segRow, carTab, 1f, 0)
        UiKit.addRowWeightedWrap(segRow, bikeTab, 1f, 6)
        UiKit.addRowWeightedWrap(segRow, customTab, 0.8f, 6)
        body.addView(segRow)

        searchInput = EditText(context).apply {
            hint = "Search e.g. Figo, Alto K10, Swift, Creta, Classic 350..."
            setTextColor(Palette.TEXT_DARK)
            setHintTextColor(Palette.TEXT_SUB)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            isSingleLine = true
            background = UiKit.flatBox(context, Palette.SURFACE, Palette.BORDER, 1, 6)
            setPadding(UiKit.dp(context, 12), UiKit.dp(context, 9), UiKit.dp(context, 12), UiKit.dp(context, 9))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = UiKit.dp(context, 8) }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { refreshList() }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        body.addView(searchInput)

        listView = object : ListView(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val maxH = (resources.displayMetrics.heightPixels * 0.40f).toInt()
                    .coerceIn(UiKit.dp(context, 120), UiKit.dp(context, 420))
                super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.EXACTLY))
            }
        }.apply {
            divider = null
            dividerHeight = UiKit.dp(context, 6)
            adapter = listAdapter
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setOnItemClickListener { _, _, position, _ ->
                filtered.getOrNull(position)?.let { chosen ->
                    onSelected(chosen)
                    dialogRef?.dismiss()
                }
            }
        }
        emptyStateTxt = TextView(context).apply {
            text = "No matching vehicle in catalog — tap Custom above to add your Car or Bike."
            setTextColor(Palette.TEXT_SUB)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            gravity = Gravity.CENTER
            setPadding(UiKit.dp(context, 16), UiKit.dp(context, 28), UiKit.dp(context, 16), UiKit.dp(context, 28))
            visibility = View.GONE
        }
        listView.emptyView = emptyStateTxt
        body.addView(listView)
        body.addView(emptyStateTxt)

        // Custom OBD2 Vehicle Form
        customScroll = object : ScrollView(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val maxH = (resources.displayMetrics.heightPixels * 0.40f).toInt()
                    .coerceIn(UiKit.dp(context, 120), UiKit.dp(context, 420))
                super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST))
            }
        }.apply {
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        val cBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = UiKit.flatBox(context, Palette.SURFACE, Palette.BORDER, 1, 8)
            setPadding(UiKit.dp(context, 12), UiKit.dp(context, 12), UiKit.dp(context, 12), UiKit.dp(context, 12))
        }
        fun fieldLabel(t: String) = TextView(context).apply {
            text = t
            setTextColor(Palette.TEXT_MUTED)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, UiKit.dp(context, 6), 0, UiKit.dp(context, 3))
        }
        fun textField(h: String) = EditText(context).apply {
            hint = h
            setTextColor(Palette.TEXT_DARK)
            setHintTextColor(Palette.TEXT_SUB)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            isSingleLine = true
            background = UiKit.flatBox(context, Palette.BG, Palette.BORDER, 1, 6)
            setPadding(UiKit.dp(context, 10), UiKit.dp(context, 8), UiKit.dp(context, 10), UiKit.dp(context, 8))
        }
        fun themedSpinner(options: List<String>, defaultIdx: Int = 0): Spinner = Spinner(context).apply {
            background = UiKit.surfaceSpinnerBg(context)
            adapter = object : ArrayAdapter<String>(context, android.R.layout.simple_spinner_item, options) {
                override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                    val tv = super.getView(position, convertView, parent) as TextView
                    tv.setTextColor(Palette.TEXT_DARK)
                    tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    tv.setPadding(UiKit.dp(context, 10), UiKit.dp(context, 8), UiKit.dp(context, 30), UiKit.dp(context, 8))
                    return tv
                }
                override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View {
                    val tv = super.getDropDownView(position, convertView, parent) as TextView
                    tv.setTextColor(Palette.TEXT_DARK)
                    tv.setBackgroundColor(Palette.SURFACE)
                    tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    tv.setPadding(UiKit.dp(context, 12), UiKit.dp(context, 10), UiKit.dp(context, 12), UiKit.dp(context, 10))
                    return tv
                }
            }
            setSelection(defaultIdx)
        }
        val spType = themedSpinner(listOf("Car (OBD-II)", "Bike / Scooter (BS6)"))
        val etBrand = textField("e.g. Ford / Maruti / Royal Enfield")
        val etModel = textField("e.g. Figo / Alto K10 / Classic 350")
        val etEng = textField("e.g. 1.4L or 350cc")
        val spFuel = themedSpinner(listOf("Petrol", "Diesel", "CNG", "Hybrid"))
        val spCyl = themedSpinner(listOf("1", "2", "3", "4", "6"), defaultIdx = 3)
        val spAsp = themedSpinner(listOf("NA", "Turbo"))
        cBox.addView(fieldLabel("CATEGORY")); cBox.addView(spType)
        cBox.addView(fieldLabel("BRAND")); cBox.addView(etBrand)
        cBox.addView(fieldLabel("MODEL")); cBox.addView(etModel)
        cBox.addView(fieldLabel("ENGINE SIZE")); cBox.addView(etEng)
        cBox.addView(fieldLabel("FUEL TYPE")); cBox.addView(spFuel)
        cBox.addView(fieldLabel("CYLINDERS")); cBox.addView(spCyl)
        cBox.addView(fieldLabel("ASPIRATION")); cBox.addView(spAsp)

        val saveCustomBtn = UiKit.rippleButton(context, "Save Custom Vehicle", Palette.OK, padV = 11, textSp = 13f) {
            val isBike = spType.selectedItemPosition == 1
            val brand = etBrand.text.toString().trim().ifBlank { "Custom" }
            val model = etModel.text.toString().trim().ifBlank { if (isBike) "BS6 Bike" else "OBD2 Car" }
            val fuel = spFuel.selectedItem.toString()
            val cyl = spCyl.selectedItem.toString().toIntOrNull() ?: 4
            val asp = spAsp.selectedItem.toString()
            val eng = etEng.text.toString().trim().ifBlank { if (isBike) "150cc FI" else "1.2L" }
            val fire = when (cyl) { 1 -> "1"; 2 -> "1-2"; 3 -> "1-2-3"; 6 -> "1-5-3-6-2-4"; else -> "1-3-4-2" }
            val prof = VehicleProfile(
                id = "custom_${System.currentTimeMillis()}",
                category = if (isBike) "bike" else "car",
                brand = brand,
                model = model,
                engine = "$eng $fuel",
                years = "Custom",
                fuel = fuel,
                cylinders = cyl,
                firingOrder = fire,
                aspiration = asp,
                injection = if (isBike) "FI" else if (fuel == "Diesel") "CRDI" else if (asp == "Turbo") "GDI" else "MPFI",
                protocol = "ISO 15765-4 CAN / Auto",
                obdProfile = if (isBike) "BIKE_FI" else if (fuel == "Diesel") "DIESEL_CRDI" else if (asp == "Turbo") "PETROL_TURBO_GDI" else "PETROL_NA",
                hasAc = !isBike,
                maxRpm = if (isBike) 10500 else if (fuel == "Diesel") 5000 else 7000,
                idleRpmMin = if (isBike) 1100 else 680,
                idleRpmMax = if (isBike) 1600 else 1050,
                defaultFuelPrice = if (fuel == "Diesel") 90.5 else if (fuel == "CNG") 82.0 else 98.5,
                connector = if (isBike) "6-Pin Euro5 OBD2 (Adapter Cable)" else "16-Pin Standard OBD-II",
                features = listOf("$cyl-Cyl DTC Map", if (fuel == "Diesel") "Common-Rail & Ripple" else "STFT/LTFT & O2", "Auto-Save Fuel Meter")
            )
            onSelected(prof)
            Toast.makeText(context, "Saved $brand $model", Toast.LENGTH_SHORT).show()
            dialogRef?.dismiss()
        }
        saveCustomBtn.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = UiKit.dp(context, 12) }
        cBox.addView(saveCustomBtn)
        customScroll.addView(cBox)
        body.addView(customScroll)

        updateTabs()

        val builder = AlertDialog.Builder(context, Palette.dialogThemeRes)
            .setView(root)
            .setCancelable(allowCancel)
        if (allowCancel) {
            builder.setNegativeButton("Close", null)
        }
        val dlg = builder.create()
        dialogRef = dlg
        dlg.show()
        dlg.window?.clearFlags(
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM
        )
        return dlg
    }
}
