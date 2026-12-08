use std::thread;

/// Nearest-neighbour resample of ARGB `pixels` (`src_w` x `src_h`) to `dst_w` x `dst_h`,
/// written as three planes (R, G, B) of `(value / 255 - mean) / std`.
pub fn preprocess(
    pixels: &[i32],
    src_w: usize,
    src_h: usize,
    dst_w: usize,
    dst_h: usize,
    mean: [f32; 3],
    std: [f32; 3],
) -> Vec<f32> {
    let plane = dst_w * dst_h;
    let mut out = vec![0f32; 3 * plane];
    if plane == 0 || src_w == 0 || src_h == 0 {
        return out;
    }
    let columns: Vec<usize> = (0..dst_w).map(|x| (x * src_w / dst_w).min(src_w - 1)).collect();
    let (red, rest) = out.split_at_mut(plane);
    let (green, blue) = rest.split_at_mut(plane);
    let workers = thread::available_parallelism().map_or(1, |n| n.get()).min(dst_h).max(1);
    let rows_per = dst_h.div_ceil(workers);
    thread::scope(|scope| {
        let chunks = red
            .chunks_mut(rows_per * dst_w)
            .zip(green.chunks_mut(rows_per * dst_w))
            .zip(blue.chunks_mut(rows_per * dst_w));
        for (index, ((r, g), b)) in chunks.enumerate() {
            let columns = &columns;
            scope.spawn(move || {
                let first = index * rows_per;
                let rows = r.len() / dst_w;
                for row in 0..rows {
                    let sy = ((first + row) * src_h / dst_h).min(src_h - 1);
                    let line = &pixels[sy * src_w..(sy + 1) * src_w];
                    let base = row * dst_w;
                    for (x, &sx) in columns.iter().enumerate() {
                        let c = line[sx] as u32;
                        r[base + x] = (((c >> 16) & 0xFF) as f32 / 255.0 - mean[0]) / std[0];
                        g[base + x] = (((c >> 8) & 0xFF) as f32 / 255.0 - mean[1]) / std[1];
                        b[base + x] = ((c & 0xFF) as f32 / 255.0 - mean[2]) / std[2];
                    }
                }
            });
        }
    });
    out
}

/// Threshold a probability map and return the 8-connected blobs as `[min_x, min_y, max_x, max_y]`
/// quadruples, in scan order. Blobs under `min_cells`, with a mean score under `box_score`, or
/// thinner than `min_side` are dropped.
pub fn components(
    map: &[f32],
    width: usize,
    height: usize,
    threshold: f32,
    min_cells: usize,
    box_score: f32,
    min_side: usize,
) -> Vec<i32> {
    let plane = width * height;
    let mut boxes = Vec::new();
    if plane == 0 || map.len() < plane {
        return boxes;
    }
    let mut visited = vec![false; plane];
    let mut queue: Vec<u32> = Vec::new();
    for start in 0..plane {
        if map[start] <= threshold || visited[start] {
            continue;
        }
        queue.clear();
        queue.push(start as u32);
        visited[start] = true;
        let (mut min_x, mut min_y, mut max_x, mut max_y) = (width, height, 0usize, 0usize);
        let mut sum = 0f32;
        let mut head = 0;
        while head < queue.len() {
            let index = queue[head] as usize;
            head += 1;
            let x = index % width;
            let y = index / width;
            min_x = min_x.min(x);
            min_y = min_y.min(y);
            max_x = max_x.max(x);
            max_y = max_y.max(y);
            sum += map[index];
            for ny in y.saturating_sub(1)..=(y + 1).min(height - 1) {
                for nx in x.saturating_sub(1)..=(x + 1).min(width - 1) {
                    let next = ny * width + nx;
                    if map[next] > threshold && !visited[next] {
                        visited[next] = true;
                        queue.push(next as u32);
                    }
                }
            }
        }
        let count = queue.len();
        if count < min_cells || sum / (count as f32) < box_score {
            continue;
        }
        if (max_x - min_x + 1).min(max_y - min_y + 1) < min_side {
            continue;
        }
        boxes.extend_from_slice(&[min_x as i32, min_y as i32, max_x as i32, max_y as i32]);
    }
    boxes
}

#[cfg(test)]
mod tests {
    use super::*;

    const MEAN: [f32; 3] = [0.485, 0.456, 0.406];
    const STD: [f32; 3] = [0.229, 0.224, 0.225];

    /// The loop PaddleOcr ran in Kotlin before, kept as the reference.
    fn reference_preprocess(p: &[i32], sw: usize, sh: usize, dw: usize, dh: usize) -> Vec<f32> {
        let plane = dw * dh;
        let mut out = vec![0f32; 3 * plane];
        for y in 0..dh {
            let sy = (y * sh / dh).min(sh - 1);
            for x in 0..dw {
                let sx = (x * sw / dw).min(sw - 1);
                let c = p[sy * sw + sx] as u32;
                let i = y * dw + x;
                out[i] = (((c >> 16) & 0xFF) as f32 / 255.0 - MEAN[0]) / STD[0];
                out[plane + i] = (((c >> 8) & 0xFF) as f32 / 255.0 - MEAN[1]) / STD[1];
                out[2 * plane + i] = ((c & 0xFF) as f32 / 255.0 - MEAN[2]) / STD[2];
            }
        }
        out
    }

    fn noise(n: usize) -> Vec<i32> {
        let mut s = 0x9E3779B9u32;
        (0..n)
            .map(|_| {
                s ^= s << 13;
                s ^= s >> 17;
                s ^= s << 5;
                s as i32
            })
            .collect()
    }

    #[test]
    fn preprocess_matches_reference() {
        for &(sw, sh, dw, dh) in &[(940, 1672, 480, 864), (50, 7, 64, 32), (3, 3, 32, 32), (1000, 40, 32, 32)] {
            let pixels = noise(sw * sh);
            assert_eq!(
                preprocess(&pixels, sw, sh, dw, dh, MEAN, STD),
                reference_preprocess(&pixels, sw, sh, dw, dh),
                "{sw}x{sh} -> {dw}x{dh}"
            );
        }
    }

    #[test]
    fn components_finds_blobs() {
        let (w, h) = (20, 10);
        let mut map = vec![0f32; w * h];
        for y in 2..5 {
            for x in 3..9 {
                map[y * w + x] = 0.9;
            }
        }
        map[8 * w + 18] = 0.9; // a lone cell: too small
        for (x, y) in [(12, 1), (13, 2), (14, 3), (15, 4), (16, 5)] {
            map[y * w + x] = 0.8; // diagonal chain joins through 8-connectivity
        }
        let boxes = components(&map, w, h, 0.2, 5, 0.45, 2);
        assert_eq!(boxes, vec![12, 1, 16, 5, 3, 2, 8, 4]);
    }

    #[test]
    fn components_drops_weak_and_thin() {
        let (w, h) = (16, 16);
        let mut map = vec![0f32; w * h];
        for x in 2..12 {
            map[5 * w + x] = 0.9; // one row thick: thinner than min_side 3
        }
        for y in 8..12 {
            for x in 2..8 {
                map[y * w + x] = 0.3; // mean 0.3 under the 0.45 floor
            }
        }
        assert!(components(&map, w, h, 0.2, 4, 0.45, 3).is_empty());
    }
}

/// PBKDF2-HMAC-SHA256, the key derivation the secret space uses for PINs and backups.
pub fn pbkdf2_sha256(password: &[u8], salt: &[u8], iterations: u32, out_len: usize) -> Vec<u8> {
    let mut out = vec![0u8; out_len];
    pbkdf2::pbkdf2_hmac::<sha2::Sha256>(password, salt, iterations, &mut out);
    out
}

#[cfg(test)]
mod pbkdf2_tests {
    use super::pbkdf2_sha256;

    fn hex(bytes: &[u8]) -> String {
        bytes.iter().map(|b| format!("{b:02x}")).collect()
    }

    // Test vectors from RFC 7914, section 11.
    #[test]
    fn rfc7914_single_iteration() {
        assert_eq!(
            hex(&pbkdf2_sha256(b"passwd", b"salt", 1, 64)),
            "55ac046e56e3089fec1691c22544b605f94185216dde0465e68b9d57c20dacbc49ca9cccf179b645991664b39d77ef317c71b845b1e30bd509112041d3a19783"
        );
    }

    #[test]
    fn rfc7914_many_iterations() {
        assert_eq!(
            hex(&pbkdf2_sha256(b"Password", b"NaCl", 80000, 64)),
            "4ddcd8f60b98be21830cee5ef22701f9641a4418d04c0414aeff08876b34ab56a1d425a1225833549adb841b51c9b3176a272bdebba1d078478f62b397f33c8d"
        );
    }
}
