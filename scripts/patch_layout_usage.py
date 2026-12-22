#!/usr/bin/env python3
from pathlib import Path
import sys
p = Path("app/src/main/res/layout/activity_main.xml")
t = p.read_text()
if "btnUsage" in t:
    print("layout usage already present")
    sys.exit(0)
if "panelA11y" not in t:
    print("layout missing panelA11y", file=sys.stderr)
    sys.exit(1)
row = '''
                    <LinearLayout android:layout_width="match_parent" android:layout_height="wrap_content"
                        android:gravity="center_vertical" android:orientation="horizontal"
                        android:paddingStart="16dp" android:paddingEnd="12dp" android:paddingTop="14dp" android:paddingBottom="14dp">
                        <FrameLayout android:layout_width="40dp" android:layout_height="40dp">
                            <View android:layout_width="match_parent" android:layout_height="match_parent" android:background="@drawable/bg_icon_chip"/>
                            <TextView android:layout_width="match_parent" android:layout_height="match_parent" android:gravity="center"
                                android:text="U" android:textColor="@color/accent" android:textSize="14sp" android:textStyle="bold"/>
                        </FrameLayout>
                        <LinearLayout android:layout_width="0dp" android:layout_height="wrap_content" android:layout_marginStart="12dp"
                            android:layout_weight="1" android:orientation="vertical">
                            <TextView android:layout_width="wrap_content" android:layout_height="wrap_content"
                                android:text="Usage Access" android:textColor="@color/text" android:textSize="15sp" android:textStyle="bold"/>
                            <TextView android:layout_width="wrap_content" android:layout_height="wrap_content" android:layout_marginTop="2dp"
                                android:text="Data penggunaan app \u00b7 auto" android:textColor="@color/text2" android:textSize="11sp"/>
                        </LinearLayout>
                        <com.google.android.material.button.MaterialButton android:id="@+id/btnUsage"
                            style="@style/Widget.Material3.Button.TonalButton" android:layout_width="wrap_content"
                            android:layout_height="40dp" android:minWidth="76dp" android:text="Allow" android:textAllCaps="false"
                            android:textSize="12sp" app:cornerRadius="12dp"/>
                    </LinearLayout>
'''
idx = t.find('android:text="R"')
if idx < 0:
    print("runtime row not found", file=sys.stderr)
    sys.exit(1)
row_start = t.rfind('                    <LinearLayout', 0, idx)
t = t[:row_start] + row + t[row_start:]
p.write_text(t)
print("layout usage injected", p.stat().st_size)
