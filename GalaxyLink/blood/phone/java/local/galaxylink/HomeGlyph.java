package local.galaxylink;

import android.graphics.*;
import android.graphics.drawable.Drawable;

/** Single-color 24-unit strokes. The laptop and header share the small menu bar mark. */
final class HomeGlyph extends Drawable {
    enum Kind { LINK, MAC, GEAR, BACK, NEXT, SEND, CLIPBOARD, PHOTO, DOCUMENT, BELL, WEB, CAMERA, HOTSPOT, FILE, LOCK, DOT }

    private final Kind kind;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();

    HomeGlyph(Kind kind, int color, int size) {
        this.kind = kind;
        paint.setColor(color);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeWidth(1.8f);
        setBounds(0,0,size,size);
        if (kind == Kind.LINK || kind == Kind.MAC) {
            path.moveTo(9.4f,7);
            path.cubicTo(11,7.38f,11.6f,8.6f,11.6f,10.4f);
            path.lineTo(11.6f,12.7f);
            path.cubicTo(11.6f,15.3f,10.5f,16.4f,7.9f,16.4f);
            path.lineTo(5.3f,16.4f);
            path.cubicTo(2.7f,16.4f,1.6f,15.3f,1.6f,12.7f);
            path.lineTo(1.6f,10.4f);
            path.cubicTo(1.6f,8.64f,2.2f,7.55f,3.4f,7.14f);
            Matrix flip = new Matrix();
            flip.setRotate(180,9,9);
            path.addPath(new Path(path),flip);
        } else if (kind == Kind.GEAR) {
            int[] offsets={-16,-10,10,16};
            for (int i=0; i<8; i++) {
                for (int j=0; j<offsets.length; j++) {
                    double a=Math.toRadians(i*45 + offsets[j]);
                    float radius=j==0 || j==3 ? 8 : 10;
                    float x=12+radius*(float)Math.cos(a), y=12+radius*(float)Math.sin(a);
                    if (i+j==0) path.moveTo(x,y); else path.lineTo(x,y);
                }
            }
            path.close();
        }
    }

    @Override public void draw(Canvas c) {
        Rect b=getBounds();
        int save=c.save();
        c.translate(b.left,b.top);
        c.scale(b.width()/24f,b.height()/24f);
        switch (kind) {
            case LINK:
                c.scale(24f/18,24f/18);
                paint.setStrokeWidth(2);
                c.drawPath(path,paint);
                break;
            case MAC:
                paint.setStrokeWidth(.56f);
                c.drawRoundRect(2.5f,4.75f,21.5f,18.25f,1.2f,1.2f,paint);
                c.drawRoundRect(1,18.25f,23,19.7f,.72f,.72f,paint);
                c.drawLine(10.65f,5.45f,13.35f,5.45f,paint);
                c.translate(8.4f,8.1f);
                c.scale(.4f,.4f);
                paint.setStrokeWidth(2);
                c.drawPath(path,paint);
                break;
            case GEAR:
                c.drawCircle(12,12,3.2f,paint);
                c.drawPath(path,paint);
                break;
            case BACK:
                c.drawLine(4,12,20,12,paint);
                c.drawLine(4,12,11,5,paint);
                c.drawLine(4,12,11,19,paint);
                break;
            case NEXT:
                c.drawLine(9,6,15,12,paint);
                c.drawLine(15,12,9,18,paint);
                break;
            case SEND:
                c.drawLine(5,19,19,5,paint);
                c.drawLine(5,5,19,5,paint);
                c.drawLine(19,5,19,19,paint);
                break;
            case CLIPBOARD:
                path.reset();
                path.moveTo(8,5); path.lineTo(6,5); path.quadTo(4,5,4,7);
                path.lineTo(4,20); path.quadTo(4,22,6,22); path.lineTo(18,22);
                path.quadTo(20,22,20,20); path.lineTo(20,7); path.quadTo(20,5,18,5);
                path.lineTo(16,5); c.drawPath(path,paint);
                c.drawRoundRect(8,2,16,7,1.5f,1.5f,paint);
                c.drawLine(8,12,16,12,paint); c.drawLine(8,16,13,16,paint);
                break;
            case PHOTO:
                c.drawRoundRect(2,3,22,21,2,2,paint);
                c.drawCircle(8,9,1.75f,paint);
                path.reset(); path.moveTo(5,21); path.lineTo(15,11); path.lineTo(22,18);
                c.drawPath(path,paint); break;
            case DOCUMENT:
                path.reset(); path.moveTo(5,2); path.lineTo(14,2); path.lineTo(20,8);
                path.lineTo(20,22); path.lineTo(5,22); path.close();
                c.drawPath(path,paint);
                c.drawLine(14,2,14,8,paint); c.drawLine(14,8,20,8,paint);
                c.drawLine(9,12,16,12,paint); c.drawLine(9,16,14,16,paint);
                break;
            case BELL:
                path.reset(); path.moveTo(3,18); path.quadTo(5.5f,15,5.5f,10);
                path.cubicTo(5.5f,1.2f,18.5f,1.2f,18.5f,10);
                path.quadTo(18.5f,15,21,18); path.close(); c.drawPath(path,paint);
                c.drawLine(12,2,12,3,paint); c.drawLine(10.5f,21.5f,13.5f,21.5f,paint);
                break;
            case WEB:
                c.drawCircle(12,12,10,paint); c.drawOval(8,2,16,22,paint);
                c.drawLine(2,12,22,12,paint); break;
            case CAMERA:
                c.drawRoundRect(2,6,22,20,2,2,paint); c.drawCircle(12,13,4,paint);
                c.drawLine(9,3,15,3,paint); break;
            case HOTSPOT:
                c.drawCircle(12,12,2,paint);
                for (int s=-50; s<180; s+=180) {
                    c.drawArc(2,2,22,22,s,100,false,paint);
                    c.drawArc(6,6,18,18,s,100,false,paint);
                }
                break;
            case FILE:
                path.reset(); path.moveTo(2,5); path.lineTo(9,5); path.lineTo(12,8);
                path.lineTo(22,8); path.lineTo(22,20); path.lineTo(2,20); path.close();
                c.drawPath(path,paint); break;
            case LOCK:
                c.drawRoundRect(4,10,20,22,2,2,paint);
                path.reset(); path.moveTo(7.5f,10); path.lineTo(7.5f,7);
                path.cubicTo(7.5f,.9f,16.5f,.9f,16.5f,7); path.lineTo(16.5f,10);
                c.drawPath(path,paint);
                c.drawLine(12,15,12,17,paint); break;
            case DOT:
                paint.setStyle(Paint.Style.FILL);
                c.drawCircle(12,12,12,paint);
                break;
        }
        c.restoreToCount(save);
    }

    @Override public int getIntrinsicWidth() { return getBounds().width(); }
    @Override public int getIntrinsicHeight() { return getBounds().height(); }
    @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); invalidateSelf(); }
    @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); invalidateSelf(); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
