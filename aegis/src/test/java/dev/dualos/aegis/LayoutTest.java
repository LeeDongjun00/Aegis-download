package dev.dualos.aegis;

import android.graphics.Rect;
import android.view.*;
import android.widget.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class) @Config(sdk=35,qualifiers="ko-rKR-w320dp-h640dp-mdpi")
public class LayoutTest {
    @Test public void actionsAndNavigationFitNarrowScreen(){
        MainActivity a=Robolectric.buildActivity(MainActivity.class).setup().get();
        for(String page:new String[]{"vault","lab"}){
            a.go(page,"");ViewGroup root=a.findViewById(android.R.id.content);
            root.measure(View.MeasureSpec.makeMeasureSpec(320,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(640,View.MeasureSpec.EXACTLY));
            root.layout(0,0,320,640);
            View primary=page.equals("vault")?new InterfaceTest().control(root,"주소 보내기"):
                (View)new InterfaceTest().find(root,"혼합 ZIP 검사").getParent();
            Rect rect=new Rect();assertTrue(primary.getGlobalVisibleRect(rect));assertTrue(rect.height()>=48);
            assertTrue(rect.left>=0&&rect.right<=320);
            LinearLayout frame=(LinearLayout)root.getChildAt(0);View nav=frame.getChildAt(frame.getChildCount()-1);
            assertTrue(nav.getGlobalVisibleRect(rect));assertEquals(640,rect.bottom);assertTrue(rect.height()>=48);
        }
    }
}
