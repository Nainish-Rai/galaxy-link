package local.galaxylink;

import android.content.*;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.os.ParcelFileDescriptor;
import android.os.PersistableBundle;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import java.io.*;
import java.nio.ByteBuffer;

public final class ImageCodecTests {
    static void check(boolean good) { if (!good) throw new AssertionError(); }

    private static final class PhotoProvider extends ContentProvider {
        public boolean onCreate() { return true; }
        public String getType(Uri uri) { return "image/png"; }
        public Cursor query(Uri uri, String[] cols, String filter, String[] args, String order) { return null; }
        public Uri insert(Uri uri, ContentValues data) { throw new AssertionError(); }
        public int update(Uri uri, ContentValues values, String where, String[] args) { throw new AssertionError(); }
        public int delete(Uri uri, String where, String[] args) { throw new AssertionError(); }
        @Override public AssetFileDescriptor openAssetFile(Uri uri,String mode) throws FileNotFoundException {
            try {
                check(mode.equals("r"));
                ByteBuffer input = ImageCodec.testSource();
                ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createPipe();
                new Thread(() -> {
                    try (OutputStream out = new ParcelFileDescriptor.AutoCloseOutputStream(pipe[1])) {
                        out.write(input.array(), input.position(), input.remaining());
                    } catch (IOException e) { throw new AssertionError(e); }
                }).start();
                return new AssetFileDescriptor(pipe[0], 0, AssetFileDescriptor.UNKNOWN_LENGTH);
            } catch (IOException e) { throw new FileNotFoundException(); }
        }
    }

    private static void shareChecks(Uri image) throws Exception {
        Intent share = new Intent(Intent.ACTION_SEND).setType("image/heif")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).putExtra(Intent.EXTRA_STREAM,image);
        check(image.equals(SharedPhoto.from(share)));
        ClipData payload = ClipData.newRawUri("sample",image);
        share.setClipData(payload);
        check(image.equals(SharedPhoto.from(share)));
        check(SharedPhoto.from(new Intent(share).setAction(Intent.ACTION_SEND_MULTIPLE))==null);
        check(SharedPhoto.from(new Intent(share).setType("video/mp4"))==null);
        Intent fallback = new Intent(share);
        fallback.removeExtra(Intent.EXTRA_STREAM);
        check(image.equals(SharedPhoto.from(fallback)));
        for (String bad : new String[]{"file:///image.png", "https://example.invalid/", "content:///foo"}) {
            Intent wrong = new Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM,Uri.parse(bad));
            check(SharedPhoto.from(wrong)==null);
        }
        check(SharedPhoto.from(new Intent(share).putExtra(Intent.EXTRA_STREAM,Uri.parse("content://other/something")))==null);
        PersistableBundle flags = new PersistableBundle();
        flags.putBoolean(ClipDescription.EXTRA_IS_SENSITIVE,true);
        payload.getDescription().setExtras(flags);
        check(SharedPhoto.from(share)==null);
        System.out.println("Single photo intent, ClipData fallback, invalid and sensitive share rejection passed");
        // Standalone app_process has no Application to create a system ContentResolver.
        ByteBuffer bytes = ImageCodec.readAsset(new PhotoProvider().openAssetFile(image,"r"));
        int size = bytes.remaining();
        Bitmap thumbnail = SharedPhoto.preview(bytes);
        check(thumbnail.getWidth()==384 && thumbnail.getHeight()==256);
        thumbnail.recycle();
        check(bytes.remaining()==size);
        check(ImageCodec.encode(bytes,false).length>32768);
        System.out.println("Synthetic content provider, share preview and encoding of the same photo passed");
    }

    private static void pickerChecks(Uri image) {
        Intent picked = new Intent().setData(image)
                .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                .putExtra("ignored", "untrusted");
        Intent clean = SharedPhoto.fromPicker(picked);
        check(clean != null && image.equals(SharedPhoto.from(clean)));
        check(clean.getFlags() == Intent.FLAG_GRANT_READ_URI_PERMISSION && !clean.hasExtra("ignored"));
        check(SharedPhoto.fromPicker(new Intent()) == null);
        check(SharedPhoto.fromPicker(new Intent().setData(Uri.parse("file:///sample.png"))) == null);
        check(SharedPhoto.fromPicker(new Intent().setData(Uri.parse("https://example.invalid"))) == null);
        ClipData items = ClipData.newRawUri("single", image);
        Intent clipOnly = new Intent();
        clipOnly.setClipData(items);
        check(image.equals(SharedPhoto.from(SharedPhoto.fromPicker(clipOnly))));
        check(SharedPhoto.fromPicker(new Intent(clipOnly).setData(Uri.parse("content://other/second"))) == null);
        PersistableBundle flags = new PersistableBundle();
        flags.putBoolean(ClipDescription.EXTRA_IS_SENSITIVE,true);
        items.getDescription().setExtras(flags);
        check(SharedPhoto.fromPicker(clipOnly)==null);
        items.getDescription().setExtras(new PersistableBundle());
        items.addItem(new ClipData.Item(image));
        check(SharedPhoto.fromPicker(clipOnly)==null);
        System.out.println("One UI picker grant, URI-only/ClipData, flag stripping and blocked invalid selections passed");
    }

    public static void main(String[] args) throws Exception {
        for (String word : new String[]{"Copy image", "Copy photo", "Copy picture to Clipboard"})
            check(CopyEvents.match(true, word) == 2);
        for (String word : new String[]{"Image copied.", "Copied image to clipboard", "Photo copied to the clipboard."})
            check(CopyEvents.match(false, word) == 2);
        check(CopyEvents.match(true, "Copy image address") == 0);
        check(CopyEvents.match(true, "Copy") == 1);
        check(CopyEvents.match(false, "Copied to clipboard.") == 1);
        check(CopyEvents.match(false, "Image copied by someone") == 0);
        Uri image = Uri.parse("content://local.galaxylink.test/sample");
        shareChecks(image);
        pickerChecks(image);
        ClipData mixed = new ClipData("test", new String[]{"text/plain","image/png"},new ClipData.Item("caption"));
        mixed.addItem(new ClipData.Item(image));
        check(mixed.getDescription().hasMimeType("image/*"));
        check(image.equals(ImageCodec.contentUri(mixed,true)));
        check(ImageCodec.contentUri(mixed,false) == null);
        check(ImageCodec.contentUri(ClipData.newRawUri("test",Uri.parse("https://example.invalid/")),true)==null);
        check(ImageCodec.contentUri(ClipData.newRawUri("test",Uri.parse("file:///sample")),true)==null);
        System.out.println("Copy actions, mixed image and text, and blocked URL/file schemes passed");
        byte[] test = ImageCodec.encode(ImageCodec.testSource(),false);
        check(test.length>32768 && test.length<=ImageCodec.MAX_IMAGE);
        Bitmap bitmap = BitmapFactory.decodeByteArray(test,0,test.length);
        check(bitmap.getWidth()==384 && bitmap.getHeight()==256 && bitmap.hasAlpha());
        bitmap.recycle();
        byte[] ble = ImageCodec.encode(ImageCodec.readBounded(new ByteArrayInputStream(test)),true);
        check(ble.length<=ImageCodec.MAX_BLE);
        System.out.println("Android image decode, alpha and re-encode passed, " + test.length + " bytes");
        Bitmap wide = Bitmap.createBitmap(5250,1000,Bitmap.Config.ARGB_8888);
        wide.eraseColor(0xff4488aa);
        ByteArrayOutputStream jpg = new ByteArrayOutputStream();
        check(wide.compress(Bitmap.CompressFormat.JPEG,95,jpg));
        wide.recycle();
        for(boolean slow : new boolean[]{false,true}) {
            byte[] encoded = ImageCodec.encode(ByteBuffer.wrap(jpg.toByteArray()),slow);
            Bitmap output = BitmapFactory.decodeByteArray(encoded,0,encoded.length);
            check(output.getWidth() == (slow ? 1280 : 4096));
            check(encoded.length <= (slow ? ImageCodec.MAX_BLE : ImageCodec.MAX_IMAGE));
            output.recycle();
        }
        try { ImageCodec.encode(ByteBuffer.wrap(new byte[]{1,2,3}),false); throw new AssertionError(); }
        catch (IOException expected) {}
        System.out.println("Large photo resize, Bluetooth limits and invalid input checks passed");
    }
}
