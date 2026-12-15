import os, json, tempfile, subprocess, urllib.parse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import yt_dlp

def search(q):
    with yt_dlp.YoutubeDL({'quiet':True,'extract_flat':True,'noplaylist':True}) as y:
        info=y.extract_info(f'ytsearch20:{q}',download=False)
    items=[]
    for e in info.get('entries') or []:
        if not e or not e.get('duration') or e['duration']>1200: continue
        items.append({'id':e['id'],'title':e.get('title'),'artist':e.get('uploader') or e.get('channel') or '',
          'thumbnail':(e.get('thumbnails') or [{}])[-1].get('url',''),'duration':e.get('duration'),
          'url':'https://www.youtube.com/watch?v='+e['id']})
    return items

def convert(url,quality):
    quality=str(quality) if str(quality) in ('128','192','320') else '192'
    with tempfile.TemporaryDirectory() as td:
        opts={'quiet':True,'noplaylist':True,'format':'bestaudio/best','outtmpl':td+'/a.%(ext)s',
          'postprocessors':[{'key':'FFmpegExtractAudio','preferredcodec':'mp3','preferredquality':quality}]}
        with yt_dlp.YoutubeDL(opts) as y:
            info=y.extract_info(url,download=True)
        if (info.get('duration') or 0)>1200: raise ValueError('limite de 20 minutos')
        data=open(td+'/a.mp3','rb').read()
    return data, info.get('title') or 'Musica', info.get('uploader') or info.get('channel') or ''

class H(BaseHTTPRequestHandler):
    def cors(self):
        self.send_header('Access-Control-Allow-Origin','*')
        self.send_header('Access-Control-Allow-Headers','Content-Type')
        self.send_header('Access-Control-Allow-Methods','GET,POST,OPTIONS')
        self.send_header('Access-Control-Expose-Headers','X-Title,X-Artist')
    def do_OPTIONS(self): self.send_response(204); self.cors(); self.end_headers()
    def do_GET(self):
        u=urllib.parse.urlparse(self.path)
        try:
            if u.path=='/api/search':
                q=urllib.parse.parse_qs(u.query).get('q',[''])[0]
                body=json.dumps({'items':search(q)}).encode()
                self.send_response(200); self.cors(); self.send_header('Content-Type','application/json')
                self.send_header('Content-Length',str(len(body))); self.end_headers(); self.wfile.write(body)
            else:
                body=b'Ju Play by Jardel API ok'
                self.send_response(200); self.cors(); self.send_header('Content-Length',str(len(body))); self.end_headers(); self.wfile.write(body)
        except Exception as e:
            body=str(e).encode()[:300]; self.send_response(502); self.cors()
            self.send_header('Content-Length',str(len(body))); self.end_headers(); self.wfile.write(body)
    def do_POST(self):
        try:
            n=int(self.headers.get('Content-Length',0)); req=json.loads(self.rfile.read(n) or b'{}')
            data,title,artist=convert(req['url'],req.get('quality','192'))
            self.send_response(200); self.cors(); self.send_header('Content-Type','audio/mpeg')
            self.send_header('X-Title',urllib.parse.quote(title)); self.send_header('X-Artist',urllib.parse.quote(artist))
            self.send_header('Content-Length',str(len(data))); self.end_headers(); self.wfile.write(data)
        except Exception as e:
            body=str(e).encode()[:300]; self.send_response(502); self.cors()
            self.send_header('Content-Length',str(len(body))); self.end_headers(); self.wfile.write(body)
    def log_message(self,*a): pass

if __name__=='__main__':
    ThreadingHTTPServer(('0.0.0.0',int(os.environ.get('PORT','7860'))),H).serve_forever()
