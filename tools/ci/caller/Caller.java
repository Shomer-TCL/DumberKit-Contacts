package test.caller;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;

/** Opens the page its extras describe, once, in its own task, as Phone, Messages and Files do. */
public class Caller extends Activity {
    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        if (saved != null) return;
        Intent from = getIntent();
        Intent i = new Intent(from.getStringExtra("act")).setPackage(from.getStringExtra("pkg"));
        String data = from.getStringExtra("data");
        i.setDataAndType(data == null ? null : Uri.parse(data), from.getStringExtra("type"));
        if (from.hasExtra("phone")) i.putExtra("phone", from.getStringExtra("phone"));
        if (from.getBooleanExtra("result", false)) startActivityForResult(i, 7); else startActivity(i);
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        Log.i("Caller", "RESULT " + result + " " + (data == null ? null : data.getData()));
    }
}
