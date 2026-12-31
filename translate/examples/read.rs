//! Reads pictures on a computer: `cargo run --release --example read -- ja-en cj <folder of readers> <folder of steps> picture...`
//! With `-` for the pair, only reads.

use std::path::Path;
use translate::{Host, Wanted};

fn main() {
    let args: Vec<String> = std::env::args().skip(1).collect();
    let [pair, script, readers, steps, pictures @ ..] = args.as_slice() else { panic!("pair, script, readers, steps, pictures") };
    let readers = Path::new(readers);
    let wanted = Wanted {
        script: script.clone(),
        detector: readers.join("detector"),
        reader: readers.join(script).join("reader"),
        characters: readers.join(script).join("characters"),
        steps: pair.split(',').filter(|one| *one != "-").map(|one| Path::new(steps).join(one)).collect(),
        ..Default::default()
    };
    let host = Host::open(wanted).unwrap();
    for name in pictures {
        let picture = image::open(name).unwrap().to_rgba8();
        let began = std::time::Instant::now();
        let all = host.picture(&picture, picture.width(), picture.height()).unwrap();
        println!("{name}: {} ms", began.elapsed().as_millis());
        for (read, meant) in all {
            println!("  {read}  =>  {meant}");
        }
    }
}
